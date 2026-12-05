package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.WorkerLoop;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FeedbackMealJobTest extends IntegrationTest {

    private static final String TYPE = "feedback.meal";
    private static final OffsetDateTime MORNING = OffsetDateTime.parse("2026-09-01T00:15:00+09:00");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired JobRegistry registry;
    @TempDir Path tmp;

    private final UUID user = UUID.randomUUID();
    private final UUID snapshot = UUID.randomUUID();

    @BeforeEach
    void seedUser() {
        jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, 'test', 175, 500)", user);
        jdbc.update("insert into medication_snapshots (id, user_id, stage) values (?, ?, 'MAINTENANCE')", snapshot, user);
    }

    @AfterEach
    void cleanUser() {
        jdbc.update("delete from task_queue where type = ? and payload ->> 'mealId' in "
                + "(select id::text from meals where user_id = ?)", TYPE, user);
        jdbc.update("delete from users where id = ?", user);
    }

    @Test
    void registeredUnderThePythonTaskType() {
        assertThat(registry.types()).contains(TYPE);
    }

    @Test
    void dinnerUsesEarlierKstMealsAndPublishesSafeDailySummary() {
        UUID breakfast = meal("BREAKFAST", MORNING, false, 500);
        evaluate(breakfast, new BigDecimal("80"), null);
        jdbc.update("""
                insert into meal_items (id, meal_id, original_food_name, display_name, source, confirmed_amount, confirmed_unit)
                values (?, ?, 'earlier', 'earlier', 'USER', 1, 'portion')
                """, UUID.randomUUID(), breakfast);
        UUID previousDay = meal("DINNER", MORNING.minusHours(1), false, 200);
        evaluate(previousDay, new BigDecimal("20"), null);
        UUID dinner = meal("DINNER", MORNING.plusHours(19), false, 600);
        evaluate(dinner, new BigDecimal("81"), new BigDecimal("95.45"));

        JsonNode result = run(dinner, request -> {
            JsonNode payload = JSON.valueToTree(request);
            assertThat(payload.at("/stage").asString()).isEqualTo("TITRATION");
            assertThat(payload.at("/dailyNutritionTotals/kcal").asDouble()).isEqualTo(1100);
            assertThat(payload.at("/intake/ratioPct").asDouble()).isEqualTo(95.5);
            assertThat(payload.at("/intake/rangePct/1").asDouble()).isEqualTo(90);
            assertThat(payload.at("/previousMeals").size()).isEqualTo(1);
            assertThat(payload.at("/previousMeals/0/items/0/displayName").asString()).isEqualTo("earlier");
            assertThat(payload.at("/previousMeals/0/qqs/quality").isNull()).isTrue();
            return response("SAFE", "cumulative dinner");
        });

        assertThat(result.at("/suggestionCount").asInt()).isZero();
        UUID mealFeedbackId = UUID.fromString(result.at("/mealFeedbackId").asString());
        UUID dailyFeedbackId = UUID.fromString(result.at("/dailyFeedbackId").asString());
        assertThat(jdbc.queryForObject("select suggestions::text from meal_feedbacks where id = ?", String.class,
                mealFeedbackId)).isEqualTo("[]");
        assertThat(jdbc.queryForObject("select quantity_score from daily_feedbacks where id = ?", BigDecimal.class,
                dailyFeedbackId)).isEqualByComparingTo("80");
        assertThat(jdbc.queryForObject("select summary from daily_feedbacks where id = ?", String.class,
                dailyFeedbackId)).isEqualTo("cumulative dinner");
        assertThat(jdbc.queryForObject("""
                select count(*) from daily_feedback_sources where daily_feedback_id = ? and meal_feedback_id = ?
                """, Integer.class, dailyFeedbackId, mealFeedbackId)).isEqualTo(1);
    }

    @Test
    void blockedSkippedMealRefreshesDailyTotalsAndPreservesExistingSafeSummary() {
        UUID breakfast = meal("BREAKFAST", MORNING, false, 500);
        evaluate(breakfast, new BigDecimal("90"), null);
        JsonNode first = run(breakfast, request -> response("SAFE", "safe breakfast"));
        UUID lunch = meal("LUNCH", MORNING.plusHours(12), true, null);
        jdbc.update("update meals set total_kcal = 600 where id = ?", breakfast);

        JsonNode second = run(lunch, request -> {
            JsonNode payload = JSON.valueToTree(request);
            assertThat(payload.at("/stage").asString()).isEqualTo("MAINTENANCE");
            assertThat(payload.at("/skipped").asBoolean()).isTrue();
            assertThat(payload.at("/items").isEmpty()).isTrue();
            assertThat(payload.at("/qqs/quantity").isNull()).isTrue();
            assertThat(payload.at("/intake").isNull()).isTrue();
            assertThat(payload.at("/satiety").isNull()).isTrue();
            return response("BLOCKED", "blocked lunch");
        });

        assertThat(second.at("/dailyFeedbackId")).isEqualTo(first.at("/dailyFeedbackId"));
        Map<String, Object> daily = jdbc.queryForMap(
                "select summary, safety_status::text, total_kcal from daily_feedbacks where user_id = ?", user);
        assertThat(daily).containsEntry("summary", "safe breakfast").containsEntry("safety_status", "SAFE");
        assertThat((BigDecimal) daily.get("total_kcal")).isEqualByComparingTo("600");
        assertThat(jdbc.queryForObject("select safety_status::text from meal_feedbacks where meal_id = ?",
                String.class, lunch)).isEqualTo("BLOCKED");
    }

    @Test
    void lateEarlierMealLeavesDinnerSummaryAndSourceInPlace() {
        UUID dinner = meal("DINNER", MORNING.plusHours(19), false, 600);
        evaluate(dinner, new BigDecimal("90"), null);
        JsonNode first = run(dinner, request -> response("SAFE", "dinner"));
        UUID breakfast = meal("BREAKFAST", MORNING, false, 400);
        evaluate(breakfast, new BigDecimal("50"), null);

        JsonNode second = run(breakfast, request -> {
            JsonNode payload = JSON.valueToTree(request);
            assertThat(payload.at("/previousMeals").isEmpty()).isTrue();
            assertThat(payload.at("/dailyNutritionTotals/kcal").asDouble()).isEqualTo(1000);
            return response("SAFE", "late breakfast");
        });

        assertThat(second.at("/dailyFeedbackId")).isEqualTo(first.at("/dailyFeedbackId"));
        UUID daily = UUID.fromString(first.at("/dailyFeedbackId").asString());
        assertThat(jdbc.queryForObject("select summary from daily_feedbacks where id = ?", String.class, daily))
                .isEqualTo("dinner");
        assertThat(jdbc.queryForObject("select quantity_score from daily_feedbacks where id = ?", BigDecimal.class, daily))
                .isEqualByComparingTo("70");
        assertThat(jdbc.queryForList("select meal_feedback_id from daily_feedback_sources where daily_feedback_id = ?",
                UUID.class, daily)).containsExactly(UUID.fromString(first.at("/mealFeedbackId").asString()));
        JsonNode suggestions = JSON.readTree(jdbc.queryForObject(
                "select suggestions::text from meal_feedbacks where meal_id = ?", String.class, breakfast));
        assertThat(suggestions.at("/0/foodName").asString()).isEqualTo("suggested");
        assertThat(suggestions.at("/0/candidateFoodRefId").isNull()).isTrue();
    }

    @Test
    void supersededEvaluationSkipsStaleFeedbackEvenWhenScoresMatch() {
        UUID meal = meal("LUNCH", MORNING, false, 500);
        evaluate(meal, new BigDecimal("80"), null);

        JsonNode result = run(meal, request -> {
            jdbc.update("delete from qqs_evaluations where meal_id = ?", meal);
            evaluate(meal, new BigDecimal("80"), null);
            return response("SAFE", "stale");
        });

        assertThat(result.at("/skipped").asString()).isEqualTo("EVALUATION_CHANGED");
        assertThat(jdbc.queryForObject("select count(*) from meal_feedbacks where meal_id = ?",
                Integer.class, meal)).isZero();
    }

    @Test
    void deletedMealCompletesWithoutCallingAi() {
        UUID meal = meal("LUNCH", MORNING, false, null);
        jdbc.update("update meals set deleted_at = now() where id = ?", meal);
        AtomicInteger calls = new AtomicInteger();

        JsonNode result = run(meal, request -> {
            calls.incrementAndGet();
            return response("SAFE", "unused");
        });

        assertThat(result.at("/skipped").asString()).isEqualTo("MEAL_NOT_FOUND");
        assertThat(calls.get()).isZero();
    }

    private UUID meal(String type, OffsetDateTime eatenAt, boolean skipped, Integer kcal) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into meals
                    (id, user_id, medication_snapshot_id, meal_type, eaten_at, status, skipped, total_kcal, raw_text)
                values (?, ?, ?, ?::meal_type, ?, 'EVALUATED', ?, ?, ?)
                """, id, user, snapshot, type, eatenAt, skipped, kcal, skipped ? null : "test meal");
        return id;
    }

    private void evaluate(UUID meal, BigDecimal quantity, BigDecimal ratio) {
        jdbc.update("""
                insert into qqs_evaluations (id, meal_id, quantity_score, intake_ratio_pct, stage_at_evaluation)
                values (?, ?, ?, ?, 'TITRATION')
                """, UUID.randomUUID(), meal, quantity, ratio);
    }

    private JsonNode run(UUID meal, Function<Map<String, Object>, Map<String, Object>> responder) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into task_queue (id, type, payload) values (?, ?, ?::jsonb)",
                id, TYPE, JSON.writeValueAsString(Map.of("mealId", meal.toString())));
        Lease claim = queue.claim(Set.of(TYPE)).orElseThrow();
        assertThat(claim.task().id()).isEqualTo(id);
        AiClient ai = mock(AiClient.class, invocation -> {
            assertThat(invocation.getMethod().getName()).isEqualTo("shortFeedback");
            return responder.apply(invocation.getArgument(0));
        });
        var props = new QueueProperties(0.05, 3, 30, 120, 1, "");
        new WorkerLoop(queue, ai, registry, props, new Heartbeat(tmp.resolve("heartbeat"))).processOne(claim);
        assertThat(jdbc.queryForObject("select status::text from task_queue where id = ?", String.class, id))
                .isEqualTo("DONE");
        return JSON.readTree(jdbc.queryForObject("select result::text from task_queue where id = ?", String.class, id));
    }

    private static Map<String, Object> response(String safety, String body) {
        return Map.of("safetyStatus", safety, "body", body, "modelVersion", "test-model", "reasoning", "test-reason",
                "suggestions", List.of(
                        Map.of("foodName", "suggested", "advice", "suggested advice", "candidateFoodRefId", "missing")));
    }
}
