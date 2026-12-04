package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MealEvaluationContractTest extends MealContractBase {
    private static final String CONFIRM = MEALS + "/{meal}/confirm";
    private static final String EVALUATION = MEALS + "/{meal}/evaluation";

    @Test
    void confirmsMealAndReadsStoredScoresWithoutFeedbackStatus() {
        Vars vars = meal(user(), "meal", foodsBody("""
                [{"foodRefId":"MCT_EGGROLL","amount":120,"unit":"g"},
                 {"foodRefId":"MCT_BANANA","amount":100,"unit":"g"}]
                """, ",\"satietyBeforePct\":25"));

        assertThat(get(vars, EVALUATION).java().body().at("/error/code").asText()).isEqualTo("NOT_CONFIRMED");

        Exchange confirmed = both("POST", CONFIRM, json("user"),
                "{\"satiety_after_pct\":72}".getBytes(StandardCharsets.UTF_8), vars, Set.of("/data/mealId"));
        assertThat(confirmed.java().status()).isEqualTo(200);
        assertThat(confirmed.java().body().at("/data/status").asText()).isEqualTo("EVALUATED");
        assertThat(confirmed.java().body().at("/data/feedbackStatus").asText()).isEqualTo("PENDING");
        assertThat(confirmed.java().body().at("/data/scores/satiety").asInt()).isEqualTo(72);

        Exchange view = get(vars, EVALUATION, "/data/mealId");
        assertThat(view.java().body().at("/data/feedbackStatus").isMissingNode()).isTrue();
        assertThat(view.java().body().at("/data/scores")).isEqualTo(confirmed.java().body().at("/data/scores"));
        sameRows(vars);
        sameAsPython("stored scores", vars, side -> storedScores(side.get("meal")));
        assertThat(storedScores(vars.java.get("meal"))).contains("PRE_DOSE|25|72|55.00");
    }

    @Test
    void reportsBothExclusionReasonsAndUsesKnownNutrition() {
        Vars vars = meal(user(), "meal", foodsBody("""
                [{"foodRefId":"MCT_EGGROLL","amount":100,"unit":"g"},
                 {"foodRefId":"MCT_NOSERV","amount":100,"unit":"g"},
                 {"foodRefId":"MCT_BANANA","amount":100,"unit":"g"}]
                """, ""));
        sql(vars, "meal", """
                update meal_items
                set confirmed_amount = 2, confirmed_unit = '개', confirmed_amount_g = null, estimated_amount_g = 100
                where meal_id = ? and food_ref_id = 'MCT_BANANA'
                """);

        Exchange confirm = both("POST", CONFIRM, json("user"),
                "{\"satietyAfterPct\":60}".getBytes(StandardCharsets.UTF_8), vars, Set.of("/data/mealId"));
        assertThat(confirm.java().status()).isEqualTo(200);
        assertThat(confirm.java().body().at("/error/code").asText()).isEqualTo("NUTRITION_NOT_MATCHED");
        assertThat(confirm.java().body().at("/error/message").asText())
                .isEqualTo("영양정보를 찾지 못한 음식 1개, 양을 g 으로 환산하지 못한 음식 1개는 합계에서 빠졌어요.");
        assertThat(confirm.java().body().at("/data/nutrients/0/current").asDouble()).isEqualTo(10.0);
        assertThat(get(vars, EVALUATION, "/data/mealId").java().body().at("/error"))
                .isEqualTo(confirm.java().body().at("/error"));
        sameRows(vars);
    }

    @Test
    void validatesBodyAndRejectsInitialAnalysis() {
        Vars vars = meal(user(), "meal");
        for (String invalid : List.of("{}", "{\"satietyAfterPct\":101}", "{\"satietyAfterPct\":null}",
                "{\"satietyAfterPct\":70,\"typo\":true}")) {
            assertThat(both("POST", CONFIRM, json("user"), invalid, vars).java().status()).isEqualTo(422);
        }
        assertThat(both("POST", MEALS + "/bad/confirm", Map.of("Content-Type", "application/json"),
                "{}", vars).java().status()).isEqualTo(401);
        sql(vars, "meal", "update meals set status = 'ANALYZING' where id = ?");
        assertThat(both("POST", CONFIRM, json("user"), "{\"satietyAfterPct\":60}", vars)
                .java().body().at("/error/code").asText()).isEqualTo("CONFLICT");
        assertThat(storedScores(vars.java.get("meal"))).isEmpty();
        sameRows(vars);
    }

    @Test
    void keepsFeedbackOnIdenticalReconfirmationAndInvalidatesItWhenSatietyChanges() {
        Vars vars = meal(user(), "meal");
        confirm(vars, 60);
        sql(vars, "meal", """
                insert into meal_feedbacks (id, user_id, meal_id, body, safety_status)
                select gen_random_uuid(), user_id, id, 'stored feedback', 'SAFE' from meals where id = ?
                """);
        confirm(vars, 60);
        assertThat(feedbackState(vars.java.get("meal"))).isEqualTo("stored feedback|SAFE");
        assertThat(queuedFeedback(vars.java.get("meal"))).isEqualTo(1);

        confirm(vars, 61);
        assertThat(feedbackState(vars.java.get("meal"))).isEqualTo("|REVIEW_REQUIRED");
        sameAsPython("feedback state", vars, side -> feedbackState(side.get("meal")));
        assertThat(queuedFeedback(vars.java.get("meal"))).isEqualTo(2);
        sameRows(vars);
    }

    @Test
    void rollsBackEvaluationSatietyAndQueuedFeedbackWhenMealTotalsCannotBeStored() {
        food("MCT_BIG_FAT", "계약고지방", "GENERAL", "0.001");
        jdbc.update("""
                update food_refs set calories = 0, protein_g = 0, fiber_g = 0, sodium_mg = 0
                where id = 'MCT_BIG_FAT'
                """);
        Vars vars = meal(user(), "meal", foodsBody("""
                [{"foodRefId":"MCT_BIG_FAT","amount":100,"unit":"g"}]
                """, ""));
        sql(vars, "meal", "update meal_items set confirmed_amount_g = 200000 where meal_id = ?");

        assertThat(confirm(vars, 60).java().status()).isEqualTo(500);
        // 쪽마다 같은 단언 — Python 쪽은 녹화한 값
        for (Integer evaluations : eachSide("evaluations", vars, side -> jdbc.queryForObject(
                "select count(*) from qqs_evaluations where meal_id = ?::uuid", Integer.class, side.get("meal")),
                Integer.class)) {
            assertThat(evaluations).isZero();
        }
        for (Integer satietyLogs : eachSide("satiety logs", vars, side -> jdbc.queryForObject(
                "select count(*) from satiety_logs where meal_id = ?::uuid", Integer.class, side.get("meal")),
                Integer.class)) {
            assertThat(satietyLogs).isZero();
        }
        for (Integer queued : eachSide("queued feedback", vars, side -> queuedFeedback(side.get("meal")),
                Integer.class)) {
            assertThat(queued).isZero();
        }
        for (String status : eachSide("meal status", vars, side -> jdbc.queryForObject(
                "select status::text from meals where id = ?::uuid", String.class, side.get("meal")), String.class)) {
            assertThat(status).isEqualTo("REVIEW_REQUIRED");
        }
    }

    private Exchange confirm(Vars vars, int afterPct) {
        return both("POST", CONFIRM, json("user"),
                ("{\"satietyAfterPct\":" + afterPct + "}").getBytes(StandardCharsets.UTF_8),
                vars, Set.of("/data/mealId"));
    }

    private int queuedFeedback(String mealId) {
        return jdbc.queryForObject("""
                select count(*) from task_queue where type = 'feedback.meal' and payload ->> 'mealId' = ?
                """, Integer.class, mealId);
    }

    private String feedbackState(String mealId) {
        return jdbc.queryForObject("""
                select concat_ws('|', coalesce(body, ''), safety_status) from meal_feedbacks where meal_id = ?::uuid
                """, String.class, mealId);
    }

    private List<String> storedScores(String mealId) {
        return jdbc.queryForList("""
                select concat_ws('|', q.stage_at_evaluation, s.satiety_before, s.satiety_after, q.intake_ratio_pct)
                from qqs_evaluations q join satiety_logs s on s.meal_id = q.meal_id
                where q.meal_id = ?::uuid
                """, String.class, mealId);
    }
}
