package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.recording.Recordings;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * GET /dashboard — 같은 데이터를 양쪽 사용자에게 만들고 응답을 비교한다. "오늘" 은 녹화 시계의 KST 날짜다 — 녹화를 KST
 * 자정을 걸쳐 하면 흔들릴 수 있다.
 */
class DashboardContractTest extends MealContractBase {
    private static final String DASHBOARD = "/api/v1/dashboard";
    private static final String BANANA = "[{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]";

    /** 재생이면 녹화한 날. 클래스를 읽을 때가 아니라 테스트 안에서 정한다. */
    private static LocalDate today() {
        return Recordings.todayKst();
    }

    private static String at(int daysAgo, String time) {
        return today().minusDays(daysAgo) + "T" + time + "+09:00";
    }

    private void evaluated(Vars v, String name, String eatenAt, String quantity, String quality, String satiety) {
        meal(v, name, foodsBody(eatenAt, BANANA, ""));
        sql(v, name, "insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                + " satiety_score) values (gen_random_uuid(), ?, 'PRE_DOSE', " + quantity + ", " + quality + ", "
                + satiety + ")");
    }

    private void stage(Vars v, String name, String stage) {
        sql(v, name, "update medication_snapshots set stage = '" + stage
                + "' where id = (select medication_snapshot_id from meals where id = ?)");
    }

    private void userSql(Vars v, String sql) {
        for (Map<String, String> side : sides(v)) {
            jdbc.update(sql, UUID.fromString(side.get("user")));
        }
    }

    private void weight(Vars v, String kg, String recordedAt) {
        userSql(v, "insert into user_states (id, user_id, weight_kg, recorded_at) values (gen_random_uuid(), ?, "
                + kg + ", '" + recordedAt + "')");
    }

    private void record(Vars v, String stage, int fromDaysAgo, Integer toDaysAgo) {
        String to = toDaysAgo == null ? "null" : "'" + today().minusDays(toDaysAgo) + "'";
        userSql(v, "insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                + " effective_from, effective_to) values (gen_random_uuid(), ?, '위고비', 0.25, 1, '" + stage + "', '"
                + today().minusDays(fromDaysAgo) + "', " + to + ")");
    }

    @Test
    void validatesPeriodAfterAuth() {
        Vars v = user();
        for (String ok : List.of("", "?period=7d", "?period=28d", "?period=all", "?period=bad&period=all", "?other=1")) {
            assertThat(get(v, DASHBOARD + ok).java().status()).as(ok).isEqualTo(200);
        }
        for (String bad : List.of("?period=", "?period", "?period=7D", "?period=7d%0A", "?period=+7d",
                "?period=all&period=bad")) {
            assertThat(get(v, DASHBOARD + bad).java().status()).as(bad).isEqualTo(422);
        }
        assertThat(both("GET", DASHBOARD + "?period=bad", Map.of(), (String) null).java().status()).isEqualTo(401);
        assertThat(both("GET", DASHBOARD, Map.of("X-User-Id", "nope"), (String) null).java().status()).isEqualTo(401);
    }

    @Test
    void unknownUserGetsEmptyDashboard() {
        for (String period : List.of("7d", "all")) {
            Exchange result = both("GET", DASHBOARD + "?period=" + period, Map.of("X-User-Id", GHOST), (String) null);
            assertThat(result.java().status()).isEqualTo(200);
            assertThat(result.java().body().at("/data/series").size()).isZero();
        }
    }

    @Test
    void aggregatesByKstDayMealTypeAndMonthWithHalfEvenRounding() {
        Vars v = user();
        evaluated(v, "a", at(0, "00:00:00"), "72", "73", "null");
        evaluated(v, "b", at(0, "00:00:01"), "73", "74", "null");
        sql(v, "b", "update meals set meal_type = 'DINNER' where id = ?");
        // 평가 없는 마지막 끼니도 그날의 대표 단계가 된다
        meal(v, "latest", foodsBody(at(0, "00:00:05"), BANANA, ""));
        stage(v, "latest", "INITIAL");
        evaluated(v, "d6", at(6, "00:00:00"), "50.50", "60", "70");
        evaluated(v, "d7", at(7, "23:59:59"), "10", "20", "30");
        evaluated(v, "d27", at(27, "00:00:00"), "40", "40", "40");
        evaluated(v, "d28", at(28, "23:59:59"), "90", "90", "90");
        evaluated(v, "old", at(75, "12:00:00"), "33", "34", "35");
        evaluated(v, "deleted", at(0, "00:00:02"), "1", "1", "1");
        sql(v, "deleted", "update meals set deleted_at = now() where id = ?");
        evaluated(v, "future", at(0, "00:00:03"), "99", "99", "99");
        sql(v, "future", "update meals set eaten_at = '" + at(-1, "00:00:00") + "' where id = ?");

        Exchange week = get(v, DASHBOARD);
        assertThat(week.java().body().at("/data/series").size()).isEqualTo(2);
        assertThat(week.java().body().at("/data/series/1/stage").asString()).isEqualTo("INITIAL");
        assertThat(week.java().body().at("/data/series/1/quantity").asInt()).isEqualTo(72);
        assertThat(week.java().body().at("/data/series/1/quality").asInt()).isEqualTo(74);
        assertThat(week.java().body().at("/data/series/1/satiety").isNull()).isTrue();
        assertThat(get(v, DASHBOARD + "?period=28d").java().body().at("/data/series").size()).isEqualTo(4);
        Exchange all = get(v, DASHBOARD + "?period=all");
        assertThat(all.java().body().at("/data/series").size()).isEqualTo(6);
        assertThat(all.java().body().at("/data/period/from").isNull()).isTrue();
    }

    @Test
    void weightSeriesTakesLastRecordOfEachKstDay() {
        Vars v = user(); // 프로필 등록이 오늘 80kg 기록을 만든다
        weight(v, "99.00", at(0, "00:00:00"));
        weight(v, "70.50", at(1, "09:00:00"));
        weight(v, "71.25", at(1, "21:00:00"));
        weight(v, "null", at(1, "23:00:00"));
        weight(v, "72.00", at(6, "00:00:00"));
        weight(v, "73.00", at(7, "23:59:59"));
        weight(v, "74.00", at(-1, "00:00:00"));

        Exchange week = get(v, DASHBOARD);
        assertThat(week.java().body().at("/data/weightSeries").size()).isEqualTo(3);
        assertThat(week.java().body().at("/data/weightSeries/1/weightKg").asDouble()).isEqualTo(71.25);
        get(v, DASHBOARD + "?period=all");
    }

    @Test
    void stageChangesIgnoreChangesBeforePeriodAndKeepFutureOnes() {
        Vars v = user();
        record(v, "INITIAL", 40, 31);
        record(v, "TITRATION", 30, 7);
        record(v, "TITRATION", 6, -2);
        record(v, "MAINTENANCE", -3, null);

        assertThat(get(v, DASHBOARD).java().body().at("/data/stageChanges").size()).isEqualTo(1);
        get(v, DASHBOARD + "?period=28d");
        assertThat(get(v, DASHBOARD + "?period=all").java().body().at("/data/stageChanges").size()).isEqualTo(2);
    }
}
