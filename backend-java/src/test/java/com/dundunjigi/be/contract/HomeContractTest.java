package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.recording.Recordings;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * GET /home — 데이터를 만들고 응답을 녹화한 Python 의 답과 비교한다. "지금" 은 녹화 시계다 — 테스트 SQL 도 DB 의
 * {@code now()} 대신 {@link Recordings#sqlNow()} 를 쓴다 (앱은 그 시계로 오늘 · 경과 분을 센다). 갱신을 KST 자정을 걸쳐
 * 하면 흔들릴 수 있다.
 */
class HomeContractTest extends MealContractBase {
    private static final String HOME = "/api/v1/home";
    private static final String BANANA = "[{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]";

    private static String today(String time) {
        return Recordings.todayKst() + "T" + time + "+09:00";
    }

    private static String kstDayStart(int plusDays) {
        return "(date_trunc('day', timezone('Asia/Seoul', " + Recordings.sqlNow() + ")) + interval '" + plusDays
                + " day') at time zone 'Asia/Seoul'";
    }

    private void banana(Vars v, String name, String eatenAt) {
        meal(v, name, foodsBody(eatenAt, BANANA, ""));
    }

    private void eatenAgo(Vars v, String name, String interval) {
        sql(v, name, "update meals set eaten_at = " + Recordings.sqlNow() + " - interval '" + interval + "' where id = ?");
    }

    private void satietyAfter(Vars v, String name, int pct) {
        sql(v, name, "insert into satiety_logs (id, meal_id, satiety_after, logged_at)"
                + " values (gen_random_uuid(), ?, " + pct + ", " + Recordings.sqlNow() + ")");
    }

    private void checkin(Vars v, String name, int offset, int pct) {
        sql(v, name, "insert into satiety_checkins (id, meal_id, checkin_offset_hours, satiety_pct)"
                + " values (gen_random_uuid(), ?, " + offset + ", " + pct + ")");
    }

    @Test
    void requiresKnownUser() {
        assertThat(both("GET", HOME, Map.of(), (String) null).java().status()).isEqualTo(401);
        assertThat(both("GET", HOME, Map.of("X-User-Id", "nope"), (String) null).java().status()).isEqualTo(401);
        assertThat(both("GET", HOME, Map.of("X-User-Id", GHOST), (String) null).java().status()).isEqualTo(404);
    }

    @Test
    void newUserHasNoMedicationStomachOrMeals() {
        Exchange result = get(user(), HOME);
        assertThat(result.java().status()).isEqualTo(200);
        assertThat(result.java().body().at("/data/medication").isNull()).isTrue();
        assertThat(result.java().body().at("/data/stomach").isNull()).isTrue();
        assertThat(result.java().body().at("/data/today/recordedCount").asInt()).isZero();
        assertThat(result.java().body().at("/data/today/missingMealTypes").size()).isEqualTo(3);
    }

    @Test
    void medicationCardMatchesCurrentView() {
        Exchange result = get(medicated(), HOME);
        assertThat(result.java().body().at("/data/medication/doseMg").asDouble()).isEqualTo(1.0);
        assertThat(result.java().body().at("/data/medication/doseChangeScheduled").asBoolean()).isFalse();
    }

    @Test
    void todayListsOnlyLivingMealsInsideKstDay() {
        Vars v = user();
        banana(v, "yesterday", today("00:00:00"));
        sql(v, "yesterday", "update meals set eaten_at = " + kstDayStart(0) + " - interval '1 second' where id = ?");
        banana(v, "tomorrow", today("00:00:00"));
        sql(v, "tomorrow", "update meals set eaten_at = " + kstDayStart(1) + " where id = ?");
        banana(v, "start", today("00:00:00"));
        meal(v, "two", foodsBody(today("00:00:01"), "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]", ""));
        // displayName 은 meal_items.id 순이고 id 는 쪽마다 난수라, 앞자리를 고정해 양쪽 순서를 맞춘다 (넣은 순서와 반대)
        sql(v, "two", "update meal_items set id = overlay(id::text placing case food_ref_id when 'MCT_BANANA'"
                + " then '00000000' else 'ffffffff' end from 1 for 8)::uuid where meal_id = ?");
        sql(v, "two", "insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score)"
                + " values (gen_random_uuid(), ?, 'PRE_DOSE', 72.50, 73.50)");
        both("POST", MEALS, json("user"),
                "{\"mealType\":\"DINNER\",\"eatenAt\":\"" + today("00:00:02") + "\",\"skipped\":true}", v);
        send(v, MealsContractTest.form("BREAKFAST", today("00:00:03"))
                .file("image", "a.jpg", "image/jpeg", JPEG).build());
        banana(v, "deleted", today("00:00:04"));
        sql(v, "deleted", "update meals set deleted_at = now() where id = ?");

        Exchange result = get(v, HOME);
        assertThat(result.java().body().at("/data/today/recordedCount").asInt()).isEqualTo(4);
        assertThat(result.java().body().at("/data/today/meals/1/displayName").asString()).isEqualTo("계약바나나, 계약계란말이");
        assertThat(result.java().body().at("/data/today/meals/1/scores/quantity").asInt()).isEqualTo(72);
        assertThat(result.java().body().at("/data/today/meals/1/scores/quality").asInt()).isEqualTo(74);
        assertThat(result.java().body().at("/data/today/meals/2/skipped").asBoolean()).isTrue();
        assertThat(result.java().body().at("/data/today/meals/3/thumbnailUrl").isNull()).isFalse();
        assertThat(result.java().body().at("/data/today/missingMealTypes").size()).isZero();
    }

    @Test
    void snackDoesNotFillMissingMainMeals() {
        Vars v = user();
        banana(v, "lunch", today("00:00:00"));
        meal(v, "snack", foodsBody(today("00:00:01"), BANANA, "").replace("\"LUNCH\"", "\"SNACK\""));

        Exchange result = get(v, HOME);
        assertThat(result.java().body().at("/data/today/recordedCount").asInt()).isEqualTo(2);
        assertThat(result.java().body().at("/data/today/meals/1/mealType").asString()).isEqualTo("SNACK");
        JsonNode missing = result.java().body().at("/data/today/missingMealTypes");
        assertThat(missing.size()).isEqualTo(2);
        assertThat(missing.get(0).asString()).isEqualTo("BREAKFAST");
        assertThat(missing.get(1).asString()).isEqualTo("DINNER");
    }

    @Test
    void stomachUsesLatestMealWithSatietyLatestCheckinAndSafeFeedbackOnly() {
        Vars v = user();
        banana(v, "older", EATEN_AT);
        eatenAgo(v, "older", "5 hours");
        satietyAfter(v, "older", 40);
        banana(v, "source", EATEN_AT);
        // 분 경계에서 30초 떨어뜨려 양쪽 요청 시각 차이에 흔들리지 않게 한다
        eatenAgo(v, "source", "90 minutes 30 seconds");
        satietyAfter(v, "source", 70);
        banana(v, "unrated", EATEN_AT);
        eatenAgo(v, "unrated", "10 minutes");

        Exchange result = get(v, HOME);
        assertThat(result.java().body().at("/data/stomach/satietyPct").asInt()).isEqualTo(70);
        assertThat(result.java().body().at("/data/stomach/minutesSinceMeal").asInt()).isEqualTo(90);
        assertThat(result.java().body().at("/data/stomach/feedbackSummary").isNull()).isTrue();

        // 나중에 저장한 것이 아니라 식후 시점이 가장 늦은 체크인
        checkin(v, "source", 3, 20);
        checkin(v, "source", 1, 55);
        sql(v, "source", "insert into meal_feedbacks (id, meal_id, user_id, body, safety_status)"
                + " select gen_random_uuid(), id, user_id, '요약 문장', 'SAFE'::safety_status from meals where id = ?");
        result = get(v, HOME);
        assertThat(result.java().body().at("/data/stomach/satietyPct").asInt()).isEqualTo(20);
        assertThat(result.java().body().at("/data/stomach/feedbackSummary").asString()).isEqualTo("요약 문장");

        for (String hidden : new String[] {"BLOCKED", "REVIEW_REQUIRED"}) {
            sql(v, "source", "update meal_feedbacks set safety_status = '" + hidden + "' where meal_id = ?");
            assertThat(get(v, HOME).java().body().at("/data/stomach/feedbackSummary").isNull()).isTrue();
        }

        sql(v, "source", "update meals set deleted_at = now() where id = ?");
        assertThat(get(v, HOME).java().body().at("/data/stomach/satietyPct").asInt()).isEqualTo(40);
    }

    @Test
    void futureSourceMealHasZeroMinutes() {
        Vars v = user();
        banana(v, "future", EATEN_AT);
        sql(v, "future", "update meals set eaten_at = " + Recordings.sqlNow() + " + interval '2 hours' where id = ?");
        satietyAfter(v, "future", 65);
        assertThat(get(v, HOME).java().body().at("/data/stomach/minutesSinceMeal").asInt()).isZero();
    }
}
