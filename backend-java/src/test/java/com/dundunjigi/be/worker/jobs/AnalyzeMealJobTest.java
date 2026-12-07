package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;

import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiRequestRejectedException;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.infra.storage.LocalDiskStorage;
import com.dundunjigi.be.infra.storage.StorageTestProps;
import com.dundunjigi.be.service.meal.MealAnalysisService;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.Skip;
import com.dundunjigi.be.worker.WorkerLoop;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Python {@code test_analyze_meal_job.py} 를 옮긴 것이다. 큐 · DB 는 실제 것을 쓰고 작업은 큐로 돌린다
 * (claim → {@link WorkerLoop#processOne}). {@code worker_does_not_commit} · {@code load_hands_over_plain_data} 는
 * Java 구조(서비스가 MANDATORY · ctx 가 record)로 대신한다 — {@link #serviceRequiresTheCallersTransaction}.
 */
class AnalyzeMealJobTest extends IntegrationTest {

    private static final String DATASET = "amj-test";
    private static final String EATEN_AT = "2026-08-22T12:30:00+00:00";
    private static final int LAST_ATTEMPT = 2; // maxAttempts 3
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired MealAnalysisService meals;
    @Autowired NutritionSearchService nutrition;
    @Autowired JobRegistry registry;
    /** 이름 매칭 중 DB 오류를 만든다. 테스트마다 실제 동작으로 되돌아간다. */
    @MockitoSpyBean FoodRefSearchRepository foods;

    private final QueueProperties props = new QueueProperties(0.05, 3, 30, 120, 1, "");
    private AnalyzeMealJob job;
    private Heartbeat heartbeat;

    @BeforeEach
    void setUp(@TempDir Path tmp) {
        cleanUp(jdbc);
        job = new AnalyzeMealJob(meals, nutrition,
                new LocalDiskStorage(StorageTestProps.local("https://signed.example", tmp.resolve("media").toString())), props);
        heartbeat = new Heartbeat(tmp.resolve("worker-heartbeat"));
    }

    /** 마지막 테스트가 심은 food_refs 도 남기지 않는다 — DB 는 테스트 클래스끼리 같이 쓴다. */
    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM task_queue");
        jdbc.update("DELETE FROM meal_items WHERE food_ref_id IN (SELECT id FROM food_refs WHERE dataset_version = ?)",
                DATASET);
        jdbc.update("DELETE FROM food_refs WHERE dataset_version = ?", DATASET);
    }

    // ─────────────────────────── Fake ───────────────────────────

    /** {@code ai-stub/schemas.py} RecognizedItem 모양. 실수는 실제 클라이언트처럼 BigDecimal 이다. */
    private static Map<String, Object> item(String name, Object amount, String unit, Object confidence,
                                            Object foodRefId, String clarifyQuestion) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("originalFoodName", name);
        m.put("estimatedAmount", amount);
        m.put("unit", unit);
        m.put("confidence", confidence);
        m.put("candidateFoodRefId", foodRefId);
        m.put("clarifyQuestion", clarifyQuestion);
        return m;
    }

    private static Map<String, Object> item(String name, Object amount, String unit, Object foodRefId) {
        return item(name, amount, unit, new BigDecimal("0.62"), foodRefId, null);
    }

    private static Map<String, Object> item(String name) {
        return item(name, 250, "g", null);
    }

    private static Map<String, Object> item() {
        return item("참치김밥");
    }

    /** {@code /analyze-meal} 호출을 기록하고 정해진 응답을 돌려주는 가짜 AI. */
    static class FakeAi implements AiClient {
        List<Map<String, Object>> items = List.of(item());
        String safetyStatus = "SAFE";
        RuntimeException error;
        Map<String, Object> response;
        Runnable before = () -> {};
        final List<Map<String, Object>> calls = new ArrayList<>();

        @SafeVarargs
        final FakeAi items(Map<String, Object>... items) {
            this.items = List.of(items);
            return this;
        }

        @Override
        public Map<String, Object> analyzeMeal(Map<String, Object> request) {
            calls.add(request);
            before.run();
            if (error != null) {
                throw error;
            }
            if (response != null) {
                return response;
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("mealId", request.get("mealId"));
            r.put("modelVersion", "stub-vision-0");
            r.put("safetyStatus", safetyStatus);
            r.put("items", items);
            return r;
        }
    }

    // ─────────────────────────── helper ───────────────────────────

    private UUID analyzingMeal(String imageKey, String rawText) {
        UUID user = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        UUID meal = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, nickname, height_cm, baseline_meal_kcal) VALUES (?, '종호', 174.0, 700.00)",
                user);
        jdbc.update("INSERT INTO medication_snapshots (id, user_id, stage) VALUES (?, ?, 'MAINTENANCE')", snapshot, user);
        jdbc.update("INSERT INTO meals (id, user_id, medication_snapshot_id, meal_type, image_key, raw_text, eaten_at,"
                        + " status) VALUES (?, ?, ?, 'LUNCH', ?, ?, ?::timestamptz, 'ANALYZING')",
                meal, user, snapshot, imageKey, rawText, EATEN_AT);
        return meal;
    }

    private UUID analyzingMeal() {
        return analyzingMeal(null, "김밥 한 줄");
    }

    private void foodRef(String id, String name) {
        jdbc.update("INSERT INTO food_refs (id, name, category, serving_size, calories, protein_g, fat_g,"
                + " carbohydrate_g, fiber_g, sodium_mg, dataset_version) VALUES (?, ?, 'GENERAL', 100.000, 50.000,"
                + " 3.000, 1.500, 4.000, 0.500, 600.000, ?)", id, name, DATASET);
    }

    /** 전제: 이 이름으로 걸리는 food_ref 가 없다. 다른 테스트 클래스가 심은 행이 남으면 여기서 분명히 실패한다. */
    private void assumeNoNameMatch(String name) {
        assertThat(queue.read(() -> nutrition.resolveByName(name)))
                .as("공유 DB 에 '%s' 와 이름이 걸리는 food_ref 가 남아 있다 — 다른 테스트의 픽스처가 새지 않았는지 본다", name)
                .isEmpty();
    }

    private UUID mealItem(UUID meal, String name, String source) {
        UUID id = UUID.randomUUID();
        boolean model = source.equals("MODEL");
        jdbc.update("INSERT INTO meal_items (id, meal_id, original_food_name, display_name, estimated_amount,"
                        + " estimated_unit, confirmed_amount, confirmed_unit, confidence, source)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::meal_item_source)",
                id, meal, name, name, model ? new BigDecimal("250.00") : null, model ? "g" : null,
                model ? null : BigDecimal.ONE, model ? null : "개", model ? new BigDecimal("0.620") : null, source);
        return id;
    }

    /** {@code services/meal.py::create_meal} 이 넣는 payload 그대로. */
    private Map<String, Object> payload(UUID meal) {
        Map<String, Object> row = jdbc.queryForMap("SELECT image_key, raw_text FROM meals WHERE id = ?", meal);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("mealId", meal.toString());
        p.put("mealType", "LUNCH");
        p.put("eatenAt", EATEN_AT);
        p.put("stage", "MAINTENANCE");
        p.put("imageKey", row.get("image_key"));
        p.put("rawText", row.get("raw_text"));
        return p;
    }

    private Lease enqueue(Map<String, Object> payload, int attempts) {
        jdbc.update("DELETE FROM task_queue");
        jdbc.update("INSERT INTO task_queue (id, type, payload, attempts) VALUES (gen_random_uuid(), ?, ?::jsonb, ?)",
                AnalyzeMealJob.TYPE, JSON.writeValueAsString(payload), attempts);
        return queue.claim(Set.of(AnalyzeMealJob.TYPE)).orElseThrow();
    }

    private WorkerLoop loop(AiClient ai) {
        return new WorkerLoop(queue, ai, new JobRegistry(List.of(job)), props, heartbeat);
    }

    /** 작업 하나를 큐로 돌리고 {@code task_queue.result} 를 돌려준다 (Skip · 건너뜀이면 null). */
    @SuppressWarnings("unchecked")
    private Map<String, Object> run(UUID meal, int attempts, AiClient ai) {
        Lease lease = enqueue(payload(meal), attempts);
        loop(ai).processOne(lease);
        String result = jdbc.queryForObject("SELECT result::text FROM task_queue WHERE id = ?", String.class,
                lease.task().id());
        return JSON.readValue(result, Map.class);
    }

    private Map<String, Object> run(UUID meal, AiClient ai) {
        return run(meal, 0, ai);
    }

    private void runFails(UUID meal, int attempts, AiClient ai) {
        Lease lease = enqueue(payload(meal), attempts);
        assertThatThrownBy(() -> loop(ai).processOne(lease)).isInstanceOf(RuntimeException.class);
    }

    private List<Map<String, Object>> items(UUID meal) {
        return jdbc.queryForList("SELECT original_food_name, display_name, estimated_amount, estimated_unit,"
                + " estimated_amount_g, confirmed_amount, confirmed_amount_g, confidence, source::text AS source,"
                + " food_ref_id FROM meal_items WHERE meal_id = ? ORDER BY original_food_name", meal);
    }

    private Map<String, Map<String, Object>> itemsByName(UUID meal) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        items(meal).forEach(i -> out.put((String) i.get("original_food_name"), i));
        return out;
    }

    private MealStatus status(UUID meal) {
        return MealStatus.valueOf(jdbc.queryForObject("SELECT status::text FROM meals WHERE id = ?", String.class, meal));
    }

    private void setStatus(UUID meal, MealStatus status) {
        jdbc.update("UPDATE meals SET status = ?::meal_status WHERE id = ?", status.name(), meal);
    }

    private void softDelete(UUID meal) {
        jdbc.update("UPDATE meals SET deleted_at = now() WHERE id = ?", meal);
    }

    private static Map<String, Object> summary(UUID meal, String status, int count) {
        return Map.of("mealId", meal.toString(), "status", status, "itemCount", count);
    }

    // ─────────────────────────── 정상 ───────────────────────────

    @Test
    void recognizedItemsAreSavedAndMealMovesToReviewRequired() {
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("참치김밥", 250, "g", null)));

        assertThat(status(meal)).isEqualTo(MealStatus.REVIEW_REQUIRED);
        List<Map<String, Object>> items = items(meal);
        assertThat(items).hasSize(1);
        Map<String, Object> i = items.get(0);
        assertThat(i.get("original_food_name")).isEqualTo("참치김밥");
        assertThat(i.get("display_name")).isEqualTo("참치김밥");
        assertThat(i.get("estimated_amount")).isEqualTo(new BigDecimal("250.00"));
        assertThat(i.get("estimated_unit")).isEqualTo("g");
        assertThat(i.get("estimated_amount_g")).isEqualTo(new BigDecimal("250.00"));
        assertThat(i.get("confidence")).isEqualTo(new BigDecimal("0.620"));
        assertThat(i.get("source")).isEqualTo("MODEL");
        // 확인 전이다 — 사용자가 말한 양은 아직 없다
        assertThat(i.get("confirmed_amount")).isNull();
        assertThat(i.get("confirmed_amount_g")).isNull();
    }

    @Test
    void aiRequestFollowsTheContract() {
        UUID meal = analyzingMeal(null, "김밥 한 줄");
        FakeAi ai = new FakeAi();
        run(meal, ai);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("mealId", meal.toString());
        expected.put("mealType", "LUNCH");
        expected.put("eatenAt", EATEN_AT);
        expected.put("stage", "MAINTENANCE");
        expected.put("imageUrl", null);
        expected.put("rawText", "김밥 한 줄");
        assertThat(ai.calls).containsExactly(expected);
    }

    @Test
    void imageUrlIsIssuedFreshFromImageKey() {
        UUID meal = analyzingMeal("meals/abc.jpg", null);
        FakeAi ai = new FakeAi();
        run(meal, ai);

        assertThat(ai.calls.get(0).get("imageUrl")).isEqualTo("https://signed.example/meals/abc.jpg");
    }

    @Test
    void emptyImageKeyIsNoImage() {
        // Python `if image_key` — 빈 문자열도 None
        UUID meal = analyzingMeal();
        Map<String, Object> payload = payload(meal);
        payload.put("imageKey", "");
        FakeAi ai = new FakeAi();
        loop(ai).processOne(enqueue(payload, 0));

        assertThat(ai.calls.get(0)).containsEntry("imageUrl", null);
    }

    @Test
    void unconvertibleAmountKeepsNumberAndUnitButNoGrams() {
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("삶은 계란", 2, "개", new BigDecimal("0.96"), null, null)));

        Map<String, Object> i = items(meal).get(0);
        assertThat(i.get("estimated_amount")).isEqualTo(new BigDecimal("2.00"));
        assertThat(i.get("estimated_unit")).isEqualTo("개");
        assertThat(i.get("estimated_amount_g")).isNull();
    }

    @Test
    void existingFoodRefIsLinkedAndUnknownOneBecomesNull() {
        foodRef("D000123", "참치김밥");
        assumeNoNameMatch("삶은 계란");
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("참치김밥", 250, "g", "D000123"), item("삶은 계란", 2, "개", "NOT_IN_DB")));

        Map<String, Map<String, Object>> byName = itemsByName(meal);
        assertThat(byName.get("참치김밥").get("food_ref_id")).isEqualTo("D000123");
        // 공공 DB 에 `삶은 계란` 비슷한 이름도 없어 이름 검색 폴백도 비어 있다
        assertThat(byName.get("삶은 계란").get("food_ref_id")).isNull();
    }

    @Test
    void missingOrUnknownCandidateFallsBackToTheTopNameCandidate() {
        foodRef("D000123", "참치김밥");
        foodRef("D000999", "참치김밥_마요");
        foodRef("KFD_EGG_SHORT", "삶은 계란");
        foodRef("KFD_EGG_LONG", "삶은 계란_반숙");
        foodRef("KFD_KIMCHI_JJIGAE", "김치찌개");
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(
                item("참치김밥", 250, "g", "D000999"),
                item("삶은 계란", 2, "개", "NOT_IN_DB"),
                item("김치찌게", 250, "g", null),
                item("존재하지않는음식", 250, "g", null)));

        Map<String, Map<String, Object>> byName = itemsByName(meal);
        assertThat(byName.get("참치김밥").get("food_ref_id")).isEqualTo("D000999");
        assertThat(byName.get("삶은 계란").get("food_ref_id")).isEqualTo("KFD_EGG_SHORT");
        assertThat(byName.get("김치찌게").get("food_ref_id")).isEqualTo("KFD_KIMCHI_JJIGAE");
        assertThat(byName.get("존재하지않는음식").get("food_ref_id")).isNull();
    }

    @Test
    void linkedItemShowsThePublicDbNameAndKeepsTheAiName() {
        foodRef("D000123", "김밥_참치");
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("참치김밥", 250, "g", "D000123")));

        Map<String, Object> i = items(meal).get(0);
        assertThat(i.get("food_ref_id")).isEqualTo("D000123");
        assertThat(i.get("display_name")).isEqualTo("김밥_참치");
        assertThat(i.get("original_food_name")).isEqualTo("참치김밥");
    }

    /** 이름 매칭(readOnly 서비스)이 complete 트랜잭션에 참여한 채 커밋까지 간다 — readOnly 가 바깥을 바꾸지 않는다. */
    @Test
    void itemLinkedByNameShowsTheMatchedPublicDbName() {
        foodRef("D000777", "참치김밥(편의점)");
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("참치김밥", 250, "g", null)));

        Map<String, Object> i = items(meal).get(0);
        assertThat(i.get("food_ref_id")).isEqualTo("D000777");
        assertThat(i.get("display_name")).isEqualTo("참치김밥(편의점)");
        assertThat(i.get("original_food_name")).isEqualTo("참치김밥");
        assertThat(status(meal)).isEqualTo(MealStatus.REVIEW_REQUIRED);
    }

    @Test
    void unlinkedItemKeepsTheAiName() {
        assumeNoNameMatch("삶은 계란");
        UUID meal = analyzingMeal();
        run(meal, new FakeAi().items(item("삶은 계란", 2, "개", "NOT_IN_DB")));

        Map<String, Object> i = items(meal).get(0);
        assertThat(i.get("food_ref_id")).isNull();
        assertThat(i.get("display_name")).isEqualTo("삶은 계란");
        assertThat(i.get("original_food_name")).isEqualTo("삶은 계란");
    }

    @Test
    void rawAiResultKeepsTheOriginalItemAndResponseMeta() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi().items(item("참치김밥", 250, "g", new BigDecimal("0.62"), null, "김밥 속재료가 참치가 맞나요?"));
        ai.safetyStatus = "REVIEW_REQUIRED";
        run(meal, ai);

        String expected = """
                {"modelVersion": "stub-vision-0", "safetyStatus": "REVIEW_REQUIRED",
                 "item": {"originalFoodName": "참치김밥", "estimatedAmount": 250, "unit": "g", "confidence": 0.62,
                          "candidateFoodRefId": null, "clarifyQuestion": "김밥 속재료가 참치가 맞나요?"}}""";
        assertThat(jdbc.queryForObject("SELECT raw_ai_result = ?::jsonb FROM meal_items WHERE meal_id = ?",
                Boolean.class, expected, meal)).isTrue();
    }

    @Test
    void safetyStatusDoesNotDecideTheMealStatus() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.safetyStatus = "BLOCKED";
        run(meal, ai);

        assertThat(status(meal)).isEqualTo(MealStatus.REVIEW_REQUIRED);
        assertThat(items(meal)).hasSize(1);
    }

    @Test
    void returnsSummaryForTaskResult() {
        UUID meal = analyzingMeal();
        Map<String, Object> result = run(meal, new FakeAi().items(item("a"), item("b")));

        assertThat(result).isEqualTo(summary(meal, "REVIEW_REQUIRED", 2));
    }

    // ─────────────────────────── 기존 항목 ───────────────────────────

    @Test
    void previousModelItemsAreReplacedButUserItemsAreKept() {
        UUID meal = analyzingMeal();
        UUID old = mealItem(meal, "옛 인식", "MODEL");
        jdbc.update("INSERT INTO user_corrections (id, meal_item_id, original_value, corrected_value)"
                + " VALUES (gen_random_uuid(), ?, '{\"a\": 1}', '{\"a\": 2}')", old);
        mealItem(meal, "사용자 추가", "USER");

        run(meal, new FakeAi().items(item("새 인식")));

        assertThat(items(meal)).extracting(i -> i.get("original_food_name")).containsExactly("사용자 추가", "새 인식");
    }

    // ─────────────────────────── 건너뛰기 (멱등성) ───────────────────────────

    @Test
    void missingMealRaises() {
        Map<String, Object> payload = payload(analyzingMeal());
        payload.put("mealId", UUID.randomUUID().toString());
        FakeAi ai = new FakeAi();
        Lease lease = enqueue(payload, 0);

        assertThatThrownBy(() -> loop(ai).processOne(lease)).hasMessageContaining("식사를 찾을 수 없다");
        assertThat(ai.calls).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", ""})
    void malformedMealIdRaises(String mealId) {
        Map<String, Object> payload = payload(analyzingMeal());
        payload.put("mealId", mealId);
        Lease lease = enqueue(payload, 0);

        assertThatThrownBy(() -> loop(new FakeAi()).processOne(lease)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void softDeletedMealIsSkipped() {
        UUID meal = analyzingMeal();
        softDelete(meal);
        FakeAi ai = new FakeAi();

        assertThat(run(meal, ai)).isNull();
        assertThat(ai.calls).isEmpty();
        assertThat(items(meal)).isEmpty();
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REVIEW_REQUIRED", "EVALUATED", "FAILED"})
    void mealNotAnalyzingIsSkipped(MealStatus s) {
        UUID meal = analyzingMeal();
        setStatus(meal, s);
        FakeAi ai = new FakeAi();

        assertThat(run(meal, ai)).isNull();
        assertThat(ai.calls).isEmpty();
        assertThat(status(meal)).isEqualTo(s);
    }

    @Test
    void recalculatingMealIsSkipped() {
        UUID meal = analyzingMeal();
        jdbc.update("UPDATE meals SET is_recalculation = true WHERE id = ?", meal);
        mealItem(meal, "사용자가 고친 것", "MODEL");
        FakeAi ai = new FakeAi();

        assertThat(run(meal, ai)).isNull();
        assertThat(ai.calls).isEmpty();
        assertThat(items(meal)).extracting(i -> i.get("display_name")).containsExactly("사용자가 고친 것");
    }

    @Test
    void secondRunAfterSuccessIsANoOp() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi().items(item("참치김밥"));
        run(meal, ai);
        run(meal, ai);

        assertThat(ai.calls).hasSize(1);
        assertThat(items(meal)).hasSize(1);
    }

    // ─────────────────────────── 실패 ───────────────────────────

    @Test
    void emptyRecognitionMarksMealFailed() {
        UUID meal = analyzingMeal();
        Map<String, Object> result = run(meal, new FakeAi().items());

        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(items(meal)).isEmpty();
        assertThat(result).isEqualTo(summary(meal, "FAILED", 0));
    }

    @Test
    void aiErrorBeforeLastAttemptPropagates() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.error = new AiUnavailableException("AI 다운");
        Lease lease = enqueue(payload(meal), LAST_ATTEMPT - 1);

        assertThatThrownBy(() -> loop(ai).processOne(lease)).isSameAs(ai.error);
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }

    @Test
    void aiErrorOnLastAttemptMarksMealFailed() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.error = new AiUnavailableException("AI 다운");

        Map<String, Object> result = run(meal, LAST_ATTEMPT, ai);

        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(items(meal)).isEmpty();
        assertThat(result).isEqualTo(summary(meal, "FAILED", 0));
    }

    @Test
    void nonRetryableAiErrorMarksMealFailedOnTheFirstAttempt() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.error = new AiRequestRejectedException(422, "/analyze-meal");

        Map<String, Object> result = run(meal, 0, ai);

        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(result).isEqualTo(summary(meal, "FAILED", 0));
    }

    @Test
    void malformedResponseIsTreatedAsAiFailure() {
        UUID meal = analyzingMeal();
        FakeAi broken = new FakeAi();
        broken.response = Map.of("mealId", meal.toString(), "items", List.of(Map.of("unit", "g")));

        runFails(meal, 0, broken);
        assertThat(items(meal)).isEmpty();

        run(meal, LAST_ATTEMPT, broken);
        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(items(meal)).isEmpty();
    }

    // ─────────────────────────── 트랜잭션 · 라우팅 ───────────────────────────

    @Test
    void serviceRequiresTheCallersTransaction() {
        assertThatThrownBy(() -> meals.find(UUID.randomUUID())).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void dispatchRoutesMealAnalyzeToThisJob() {
        assertThat(registry.get(AnalyzeMealJob.TYPE)).isInstanceOf(AnalyzeMealJob.class);

        UUID meal = analyzingMeal();
        new WorkerLoop(queue, new FakeAi(), registry, props, heartbeat).processOne(enqueue(payload(meal), 0));

        assertThat(status(meal)).isEqualTo(MealStatus.REVIEW_REQUIRED);
    }

    // ─────────────────────────── 리뷰 반영: 식사가 ANALYZING 에 멈추지 않는다 ───────────────────────────

    static List<Map<String, Object>> badItems() {
        return List.of(
                item("가".repeat(256)), // String(255)
                item("참치김밥", 250, "공기(약 210g, 흰쌀밥 기준)" + "x".repeat(20), null), // String(32)
                item("김\u0000밥"), // Postgres text 가 거부한다
                item("참치김밥", 250, "g", 123), // varchar = integer 오류
                item("참치김밥", 250, "g", new BigDecimal("1.5"), null, null),
                item("참치김밥", -1, "g", null),
                item("참치김밥", Double.NaN, "g", null));
    }

    @ParameterizedTest
    @MethodSource("badItems")
    void contractViolationIsAiFailureNotDbError(Map<String, Object> badItem) {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi().items(badItem);

        runFails(meal, 0, ai);

        Map<String, Object> result = run(meal, LAST_ATTEMPT, ai);
        assertThat(result).containsEntry("status", "FAILED");
        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(items(meal)).isEmpty();
    }

    /** 검증하지 않는 필드(clarifyQuestion)의 NUL 은 raw_ai_result(jsonb)에서만 터진다 — 모르는 DB 오류의 대표. */
    @Test
    void dbErrorWhileWritingOnLastAttemptMarksMealFailed() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi().items(item("참치김밥", 250, "g", new BigDecimal("0.62"), null, "속재료\u0000가"));

        Map<String, Object> result = run(meal, LAST_ATTEMPT, ai);

        assertThat(result).isEqualTo(summary(meal, "FAILED", 0));
        assertThat(status(meal)).isEqualTo(MealStatus.FAILED); // SAVEPOINT 만 되돌려 같은 트랜잭션으로 썼다
        assertThat(items(meal)).isEmpty();
    }

    @Test
    void dbErrorRollsBackToTheSavepointKeepingPreviousItems() {
        UUID meal = analyzingMeal();
        mealItem(meal, "옛 인식", "MODEL");
        FakeAi ai = new FakeAi().items(item("새 인식"), item("참치김밥", 250, "g", new BigDecimal("0.62"), null, "\u0000"));

        run(meal, LAST_ATTEMPT, ai);

        assertThat(status(meal)).isEqualTo(MealStatus.FAILED);
        assertThat(items(meal)).extracting(i -> i.get("original_food_name")).containsExactly("옛 인식");
    }

    @Test
    void dbErrorWhileWritingBeforeLastAttemptPropagates() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi().items(item("참치김밥", 250, "g", new BigDecimal("0.62"), null, "속재료\u0000가"));

        runFails(meal, 0, ai);
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }

    /** 이름 매칭 읽기가 실제 DB 오류를 내 트랜잭션을 aborted 로 만든다 — Python 은 _link 도 begin_nested 안이다. */
    private FakeAi nameMatchingFailsInTheDb() {
        doAnswer(inv -> jdbc.queryForObject("SELECT 1/0", Integer.class)).when(foods).searchByTokens(anyList(), anyInt());
        return new FakeAi().items(item("참치김밥", 250, "g", null));
    }

    @Test
    void dbErrorWhileMatchingNamesOnLastAttemptMarksMealFailed() {
        UUID meal = analyzingMeal();
        mealItem(meal, "옛 인식", "MODEL");
        FakeAi ai = nameMatchingFailsInTheDb();

        Map<String, Object> result = run(meal, LAST_ATTEMPT, ai);

        assertThat(result).isEqualTo(summary(meal, "FAILED", 0));
        assertThat(status(meal)).isEqualTo(MealStatus.FAILED); // ANALYZING 에 멈추지 않는다
        assertThat(items(meal)).extracting(i -> i.get("original_food_name")).containsExactly("옛 인식");
    }

    @Test
    void dbErrorWhileMatchingNamesBeforeLastAttemptPropagates() {
        UUID meal = analyzingMeal();
        FakeAi ai = nameMatchingFailsInTheDb();

        runFails(meal, 0, ai);
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }

    @Test
    void mealDeletedDuringAiCallIsNotWritten() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.before = () -> softDelete(meal); // 다른 요청이 커밋한 soft delete

        assertThat(run(meal, ai)).isNull();
        assertThat(items(meal)).isEmpty();
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }

    // ─────────────────────────── 3단계 계약 ───────────────────────────

    @Test
    void loadSkipsWithoutCallingAi() {
        UUID meal = analyzingMeal();
        setStatus(meal, MealStatus.REVIEW_REQUIRED);
        Lease lease = enqueue(payload(meal), 0);

        assertThat(queue.read(() -> job.load(lease.task()))).isEqualTo(new Skip(null));
    }

    @Test
    void loadHandsOverPlainData() {
        UUID meal = analyzingMeal();
        Lease lease = enqueue(payload(meal), 0);

        assertThat(queue.read(() -> job.load(lease.task())))
                .isEqualTo(new AnalyzeMealContext(meal, lease.task().payload()));
    }

    @Test
    void aiErrorOnLastAttemptSkipsAMealDeletedMeanwhile() {
        UUID meal = analyzingMeal();
        FakeAi ai = new FakeAi();
        ai.before = () -> softDelete(meal);
        ai.error = new AiUnavailableException("AI 다운");

        assertThat(run(meal, LAST_ATTEMPT, ai)).isNull();
        assertThat(status(meal)).isEqualTo(MealStatus.ANALYZING);
    }
}
