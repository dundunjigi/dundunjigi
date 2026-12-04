package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.support.recording.Recordings;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 장기 피드백 조회 · 새로고침 — 같은 데이터를 양쪽 사용자에게 만들고 응답을 비교한다. "오늘" 은 녹화 시계의 KST 날짜다 —
 * 녹화를 KST 자정을 걸쳐 하면 흔들릴 수 있다.
 */
class InsightsContractTest extends MealContractBase {
    private static final String LONG_TERM = "/api/v1/insights/long-term";
    private static final String BANANA = "[{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]";

    /** 재생이면 녹화한 날. 클래스를 읽을 때가 아니라 테스트 안에서 정한다. */
    private static LocalDate today() {
        return Recordings.todayKst();
    }

    /**
     * 행의 updated_at (stale 기준 · generatedAt). 계약 비교는 시각의 모양만 보므로 값은 따로 단언한다 — 녹화한 Python 의
     * generatedAt 과 같아야 하므로 지금 시각이 아니라 오늘에서 정한다: 오늘 KST 0시의 1시간 전. 테스트가 만드는 식사 ·
     * 투약 기록(created_at = DB 의 now())은 모두 이보다 뒤다.
     */
    private static OffsetDateTime since() {
        return today().atStartOfDay(PythonTime.KST).toOffsetDateTime().minusHours(1);
    }

    /** feedback.long 작업은 워커 테스트와 같은 큐에 남는다 — 지운다. */
    @AfterAll
    static void cleanTasks(@Autowired JdbcTemplate jdbc) {
        jdbc.update("delete from task_queue where type = 'feedback.long'");
    }

    private static String day(int daysAgo) {
        return today().minusDays(daysAgo).toString();
    }

    private static String at(int daysAgo, String time) {
        return day(daysAgo) + "T" + time + "+09:00";
    }

    private void userSql(Vars v, String sql) {
        for (Map<String, String> side : sides(v)) {
            jdbc.update(sql, UUID.fromString(side.get("user")));
        }
    }

    private void row(Vars v, String type, String start, String end, String safety) {
        userSql(v, "insert into long_term_feedbacks (id, user_id, period_type, period_start, period_end,"
                + " trend_summary, recommendation, safety_status, created_at, updated_at) values (gen_random_uuid(), ?, '"
                + type + "', '" + start + "', '" + end + "', '추세 " + start + "', '제안', '" + safety + "', '"
                + since().minusHours(5) + "', '" + since() + "')");
    }

    private void task(Vars v, String type, String status, String periodStart, int minutesAgo) {
        userSql(v, "insert into task_queue (id, type, payload, status, created_at, next_run_at) values"
                + " (gen_random_uuid(), 'feedback.long', jsonb_build_object('userId', (?::uuid)::text, 'periodType', '"
                + type + "', 'periodStart', '" + periodStart + "', 'periodEnd', '" + day(0) + "'), '" + status
                + "', now() - interval '" + minutesAgo + " minutes', now() + interval '1 day')");
    }

    /** since 보다 먼저 기록된 식사. */
    private void oldMeal(Vars v, String name, String eatenAt) {
        meal(v, name, foodsBody(eatenAt, BANANA, ""));
        sql(v, name, "update meals set created_at = '" + since().minusHours(2) + "' where id = ?");
    }

    private void evaluation(Vars v, String name, OffsetDateTime computedAt) {
        sql(v, name, "insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, computed_at)"
                + " values (gen_random_uuid(), ?, 'PRE_DOSE', 70, '" + computedAt + "')");
    }

    private String reason(Vars v, String query) {
        var body = get(v, LONG_TERM + query).java().body();
        assertThat(body.at("/data/stale").asBoolean()).isEqualTo(!body.at("/data/staleReason").isNull());
        return body.at("/data/staleReason").isNull() ? null : body.at("/data/staleReason").asString();
    }

    @Test
    void validatesPeriodAfterAuth() {
        Vars v = user();
        for (String ok : List.of("", "?period=7d", "?period=28d", "?period=all", "?period=bad&period=all", "?other=1")) {
            assertThat(get(v, LONG_TERM + ok).java().status()).as(ok).isEqualTo(200);
        }
        for (String bad : List.of("?period=", "?period", "?period=7D", "?period=7d%0A", "?period=+7d",
                "?period=all&period=bad")) {
            assertThat(get(v, LONG_TERM + bad).java().status()).as(bad).isEqualTo(422);
        }
        assertThat(both("GET", LONG_TERM + "?period=bad", Map.of(), (String) null).java().status()).isEqualTo(401);
        assertThat(both("GET", LONG_TERM, Map.of("X-User-Id", "nope"), (String) null).java().status()).isEqualTo(401);
        assertThat(both("GET", LONG_TERM, Map.of("X-User-Id", GHOST), (String) null).java().status()).isEqualTo(200);
    }

    @Test
    void statusWithoutRowFollowsTheLatestTask() {
        for (String status : List.of("PENDING", "PROCESSING", "FAILED", "DONE")) {
            Vars v = user();
            task(v, "WEEKLY", "DONE".equals(status) ? "FAILED" : "DONE", day(6), 10); // 더 옛 작업은 보지 않는다
            task(v, "WEEKLY", status, day(6), 1);
            task(v, "MONTHLY", "PENDING", day(27), 0); // 다른 유형은 보지 않는다
            get(v, LONG_TERM);
        }
        Vars none = user();
        assertThat(get(none, LONG_TERM).java().body().at("/data/feedbackStatus").asString()).isEqualTo("PENDING");
        assertThat(get(none, LONG_TERM + "?period=all").java().body().at("/data/period/from").isNull()).isTrue();
        get(none, LONG_TERM + "?period=28d");
    }

    @Test
    void picksTheLatestRowAndExposesTextOnlyWhenSafe() {
        for (String safety : List.of("SAFE", "BLOCKED", "REVIEW_REQUIRED")) {
            Vars v = user();
            row(v, "WEEKLY", day(20), day(14), "SAFE");
            row(v, "WEEKLY", day(8), day(2), safety);
            row(v, "ALL", "1970-01-01", day(1), safety);
            Exchange latest = get(v, LONG_TERM);
            var body = latest.java().body();
            for (var side : List.of(latest.python().body(), body)) {
                assertThat(side.at("/data/generatedAt").asString()).isEqualTo(PythonTime.kstIso(since()));
            }
            assertThat(body.at("/data/period/from").asString()).isEqualTo(day(8));
            assertThat(body.at("/data/trendSummary").isNull()).isEqualTo(!"SAFE".equals(safety));
            assertThat(get(v, LONG_TERM + "?period=all").java().body().at("/data/period/from").isNull()).isTrue();
            get(v, LONG_TERM + "?period=28d");
        }
    }

    @Test
    void insufficientNewerRunHidesTheOldRow() {
        for (String status : List.of("DONE", "FAILED", "PENDING")) {
            Vars v = user();
            row(v, "WEEKLY", day(7), day(1), "SAFE");
            task(v, "WEEKLY", status, day(6), 1);
            assertThat(get(v, LONG_TERM).java().body().at("/data/dataSufficient").asBoolean())
                    .isEqualTo(!"DONE".equals(status));
        }
        Vars same = user();
        row(same, "WEEKLY", day(6), day(0), "SAFE");
        task(same, "WEEKLY", "DONE", day(6), 1);
        assertThat(get(same, LONG_TERM).java().body().at("/data/dataSufficient").asBoolean()).isTrue();
    }

    @Test
    void staleReasonsFollowTheirPriority() {
        Vars v = user();
        row(v, "WEEKLY", day(6), day(0), "SAFE");
        assertThat(reason(v, "")).isNull();

        oldMeal(v, "quiet", at(1, "08:00:00")); // 평가된 적 없는 옛 식사
        evaluation(v, "quiet", since().minusMinutes(1));
        oldMeal(v, "unrated", at(1, "09:00:00"));
        meal(v, "before", foodsBody(at(7, "23:59:59"), BANANA, "")); // 창 밖
        meal(v, "later", foodsBody(at(0, "00:00:03"), BANANA, ""));
        sql(v, "later", "update meals set eaten_at = '" + at(-1, "00:00:00") + "' where id = ?");
        assertThat(reason(v, "")).isNull();

        meal(v, "fresh", foodsBody(at(0, "00:00:00"), BANANA, ""));
        assertThat(reason(v, "")).isEqualTo("NEW_MEALS");

        userSql(v, "insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                + " effective_from) values (gen_random_uuid(), ?, '위고비', 0.25, 1, 'INITIAL', '" + day(2) + "')");
        assertThat(reason(v, "")).isEqualTo("STAGE_CHANGED");

        oldMeal(v, "edited", at(2, "08:00:00"));
        sql(v, "edited", "update meals set is_recalculation = true where id = ?");
        assertThat(reason(v, "")).isEqualTo("MEAL_EDITED");

        oldMeal(v, "gone", at(3, "08:00:00"));
        sql(v, "gone", "update meals set deleted_at = now() where id = ?");
        assertThat(reason(v, "")).isEqualTo("MEAL_DELETED");
    }

    @Test
    void staleCheckEndsTodayNotAtTheRowsPeriodEnd() {
        Vars v = user();
        row(v, "WEEKLY", day(8), day(2), "SAFE");
        assertThat(reason(v, "")).isNull();

        meal(v, "afterWindow", foodsBody(at(0, "00:00:00"), BANANA, ""));
        assertThat(reason(v, "")).isEqualTo("NEW_MEALS");

        userSql(v, "insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                + " effective_from) values (gen_random_uuid(), ?, '위고비', 0.25, 1, 'INITIAL', '" + day(0) + "')");
        assertThat(reason(v, "")).isEqualTo("STAGE_CHANGED");
    }

    @Test
    void reconfirmationAfterGenerationCountsAsEdit() {
        Vars v = user();
        row(v, "ALL", "1970-01-01", day(0), "SAFE");
        oldMeal(v, "old", "2025-01-02T08:00:00+09:00");
        evaluation(v, "old", since().plusMinutes(1));
        assertThat(reason(v, "?period=all")).isEqualTo("MEAL_EDITED");
    }

    @Test
    void meaninglessChangesDoNotMarkStale() {
        Vars v = user();
        row(v, "MONTHLY", day(27), day(0), "SAFE");
        // since 뒤에 만들고 지운 식사, since 앞에 지운 식사, 창 밖 · since 앞에 등록한 투약 기록
        meal(v, "shortLived", foodsBody(at(1, "08:00:00"), BANANA, ""));
        sql(v, "shortLived", "update meals set deleted_at = now() where id = ?");
        oldMeal(v, "goneBefore", at(1, "09:00:00"));
        sql(v, "goneBefore", "update meals set deleted_at = '" + since().minusMinutes(1) + "' where id = ?");
        userSql(v, "insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                + " effective_from, effective_to) values (gen_random_uuid(), ?, '위고비', 0.25, 1, 'INITIAL', '" + day(28)
                + "', '" + day(2) + "')");
        userSql(v, "insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                + " effective_from, created_at) values (gen_random_uuid(), ?, '위고비', 0.5, 5, 'TITRATION', '" + day(1)
                + "', '" + since().minusMinutes(1) + "')");
        assertThat(reason(v, "?period=28d")).isNull();
    }

    private static final String REFRESH = LONG_TERM + "/refresh";

    private List<String> tasks(String user) {
        return jdbc.query("select (payload - 'userId')::text, payload ->> 'userId' = ?, status::text, attempts"
                        + " from task_queue where type = 'feedback.long' and payload ->> 'userId' = ?"
                        + " order by created_at",
                (rs, i) -> rs.getString(1) + "|" + rs.getBoolean(2) + "|" + rs.getString(3) + "|" + rs.getInt(4),
                user, user);
    }

    private Exchange refresh(Vars v, String body) {
        return both("POST", REFRESH, json("user"), body, v);
    }

    private void sameTasks(Vars v) {
        sameAsPython("tasks", v, side -> tasks(side.get("user")));
    }

    @Test
    void refreshEnqueuesTheSamePayloadAndSkipsWhileInFlight() {
        Vars v = user();
        for (String period : List.of("7d", "28d", "all", "7d")) {
            Exchange result = refresh(v, "{\"period\":\"" + period + "\"}");
            assertThat(result.java().status()).isEqualTo(202);
        }
        assertThat(tasks(v.java.get("user"))).hasSize(3);
        sameTasks(v);

        userSql(v, "update task_queue set status = 'PROCESSING' where payload ->> 'userId' = (?::uuid)::text");
        refresh(v, "{\"period\":\"7d\"}");
        assertThat(tasks(v.java.get("user"))).hasSize(3);

        for (String finished : List.of("DONE", "FAILED")) {
            userSql(v, "update task_queue set status = '" + finished + "' where payload ->> 'userId' = (?::uuid)::text");
            refresh(v, "{\"period\":\"7d\"}");
            sameTasks(v);
        }
        assertThat(tasks(v.java.get("user"))).hasSize(5);
    }

    @Test
    void refreshReadsTheBodyLikePydantic() {
        Vars v = user();
        for (String body : List.of("{\"period\":\"all\",\"extra\":1}", "{\"period\":\"bad\",\"period\":\"28d\"}")) {
            assertThat(refresh(v, body).java().status()).as(body).isEqualTo(202);
        }
        for (String body : List.of("{}", "{\"period\":null}", "{\"period\":7}", "{\"period\":\"7D\"}",
                "{\"period\":\" 7d\"}", "{\"period\":[\"7d\"]}", "{\"Period\":\"7d\"}", "[]", "null", "\"7d\"", "{",
                "")) {
            assertThat(refresh(v, body).java().status()).as(body).isEqualTo(422);
        }
        refresh(v, null);
        both("POST", REFRESH, as("user"), "{\"period\":\"7d\"}", v);
        both("POST", REFRESH, Map.of("Content-Type", "text/plain", "X-User-Id", "{user}"), "{\"period\":\"7d\"}", v);
        assertThat(tasks(v.java.get("user"))).hasSize(2);
        sameTasks(v);
    }

    @Test
    void refreshChecksJsonThenAuthThenBodyAndAcceptsUnknownUsers() {
        Map<String, String> anonymous = Map.of("Content-Type", "application/json");
        assertThat(both("POST", REFRESH, anonymous, "{").java().status()).isEqualTo(422);
        assertThat(both("POST", REFRESH, anonymous, "{\"period\":\"bad\"}").java().status()).isEqualTo(401);
        // 양쪽이 같은 큐를 본다 — 없는 사용자 id 를 쪽마다 다르게 준다
        Vars v = new Vars().put("user", UUID.randomUUID().toString(), UUID.randomUUID().toString());
        assertThat(refresh(v, "{\"period\":\"7d\"}").java().status()).isEqualTo(202);
        assertThat(tasks(v.java.get("user"))).hasSize(1);
        sameTasks(v);
    }
}
