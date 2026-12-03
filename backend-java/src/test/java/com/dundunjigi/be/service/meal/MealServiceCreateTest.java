package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonIsoFormat;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.domain.medication.MedicationRecord;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.UserService;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** services.meal.create_meal · create_meal_from_foods · create_skipped_meal — 한 트랜잭션에 무엇이 함께 쓰이는가. */
class MealServiceCreateTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MealService service;
    @Autowired UserService users;
    @Autowired MedicationRecordRepository records;
    @Autowired JdbcTemplate jdbc;

    /** 공유 DB 에 남기면 이름 검색을 하는 다른 클래스의 결과가 흔들린다. */
    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM meal_items WHERE food_ref_id LIKE ?", "MSCT\\_%");
        jdbc.update("DELETE FROM food_refs WHERE id LIKE ?", "MSCT\\_%");
    }

    UUID user() {
        return users.createProfile(new ProfileCreateRequest(
                "m", new BigDecimal("170"), new BigDecimal("70"), new BigDecimal("600"))).userId();
    }

    /**
     * 저장된 단계를 그대로 둔다 — 시작일이 오래돼 다시 판정하면 TITRATION 이 아니다. 스냅샷이 이 값을 복사하는지
     * (다시 판정하지 않는지) 본다.
     */
    UUID userWithMedication(DrugName drug, String dose, MedicationStage stage) {
        UUID user = user();
        records.save(new MedicationRecord(user, drug, new BigDecimal(dose), 7, stage, LocalDate.of(2020, 1, 6)));
        return user;
    }

    /** meal_items.food_ref_id 는 food_refs FK 다. 다른 테스트와 겹치지 않게 id 를 매번 새로 만든다. */
    String foodRef(String name) {
        String id = "MSCT_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                insert into food_refs (id, name, category, serving_size, calories, protein_g, fat_g, carbohydrate_g,
                                       fiber_g, sodium_mg, dataset_version)
                values (?, ?, 'GENERAL'::food_category, 100, 50, 3, 1.5, 4, 0.5, 600, 'test')""", id, name);
        return id;
    }

    static PyDateTime at(String iso) {
        return PythonIsoFormat.parse(iso).orElseThrow();
    }

    Map<String, Object> snapshotOf(UUID mealId) {
        return jdbc.queryForMap("select s.user_id, s.source_record_id, s.drug_name, s.dose_mg, s.injection_count,"
                + " s.stage::text as stage from meals m join medication_snapshots s on s.id = m.medication_snapshot_id"
                + " where m.id = ?", mealId);
    }

    JsonNode payloadOf(UUID mealId) {
        return JSON.readTree(jdbc.queryForObject(
                "select payload::text from task_queue where payload->>'mealId' = ?", String.class, mealId.toString()));
    }

    @Test
    void photo_meal_writes_snapshot_meal_satiety_and_task_in_one_transaction() {
        UUID user = userWithMedication(DrugName.WEGOVY, "1.0", MedicationStage.TITRATION);
        UUID recordId = records.findByUserIdAndEffectiveToIsNull(user).orElseThrow().getId();

        MealCreated r = service.createPhotoMeal(user, MealType.LUNCH, at("2026-09-23T12:30:00.5+09:00"),
                "meals/k.jpg", 40);

        assertThat(r.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(r.steps()).isEqualTo(MealEditing.INITIAL_ANALYSIS_STEPS);
        assertThat(r.pollIntervalMs()).isEqualTo(1500);
        assertThat(r.timeoutMs()).isEqualTo(30000);

        Map<String, Object> task = jdbc.queryForMap(
                "select type, payload::text as p from task_queue where payload->>'mealId' = ?", r.mealId().toString());
        assertThat(task.get("type")).isEqualTo("meal.analyze");
        JsonNode payload = JSON.readTree((String) task.get("p"));
        // jsonb 는 키를 정렬해 저장하므로 순서는 여기서 못 본다 — 키 집합과 값만 본다
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder(
                "mealId", "mealType", "eatenAt", "stage", "imageKey");
        assertThat(payload.get("mealId").asString()).isEqualTo(r.mealId().toString());
        assertThat(payload.get("mealType").asString()).isEqualTo("LUNCH");
        assertThat(payload.get("eatenAt").asString()).isEqualTo("2026-09-23T12:30:00.500000+09:00");
        assertThat(payload.get("stage").asString()).isEqualTo("TITRATION");
        assertThat(payload.get("imageKey").asString()).isEqualTo("meals/k.jpg");

        Map<String, Object> meal = jdbc.queryForMap("select user_id, meal_type::text as t, image_key, raw_text,"
                + " status::text as s, skipped, is_recalculation, eaten_at from meals where id = ?", r.mealId());
        assertThat(meal.get("user_id")).isEqualTo(user);
        assertThat(meal.get("t")).isEqualTo("LUNCH");
        assertThat(meal.get("image_key")).isEqualTo("meals/k.jpg");
        assertThat(meal.get("raw_text")).isNull();
        assertThat(meal.get("s")).isEqualTo("ANALYZING");
        assertThat(meal.get("skipped")).isEqualTo(false);
        assertThat(meal.get("is_recalculation")).isEqualTo(false);
        assertThat(jdbc.queryForObject("select eaten_at = '2026-09-23T03:30:00.5Z'::timestamptz from meals where id = ?",
                Boolean.class, r.mealId())).isTrue();

        // 스냅샷은 현재 기록의 값을 복사한다 (단계를 다시 판정하지 않는다)
        Map<String, Object> snap = snapshotOf(r.mealId());
        assertThat(snap.get("user_id")).isEqualTo(user);
        assertThat(snap.get("source_record_id")).isEqualTo(recordId);
        assertThat(snap.get("drug_name")).isEqualTo("위고비");
        assertThat((BigDecimal) snap.get("dose_mg")).isEqualByComparingTo("1.0");
        assertThat(snap.get("injection_count")).isEqualTo(7);
        assertThat(snap.get("stage")).isEqualTo("TITRATION");

        Map<String, Object> satiety = jdbc.queryForMap(
                "select satiety_before, satiety_after, logged_at from satiety_logs where meal_id = ?", r.mealId());
        assertThat(satiety.get("satiety_before")).isEqualTo(40);
        assertThat(satiety.get("satiety_after")).isNull();
        assertThat(satiety.get("logged_at")).isNotNull();
    }

    @Test
    void user_without_medication_gets_pre_dose_snapshot() {
        UUID user = user();
        MealCreated r = service.createPhotoMeal(user, MealType.DINNER, at("2026-09-23T19:00:00+09:00"),
                "meals/d.jpg", null);

        Map<String, Object> snap = snapshotOf(r.mealId());
        assertThat(snap.get("stage")).isEqualTo("PRE_DOSE");
        assertThat(snap.get("source_record_id")).isNull();
        assertThat(snap.get("drug_name")).isNull();
        assertThat(snap.get("dose_mg")).isNull();
        assertThat(snap.get("injection_count")).isNull();
        assertThat(payloadOf(r.mealId()).get("stage").asString()).isEqualTo("PRE_DOSE");
        assertThat(payloadOf(r.mealId()).get("eatenAt").asString()).isEqualTo("2026-09-23T19:00:00+09:00");
        // 식전 포만감이 없으면 행을 만들지 않는다
        assertThat(jdbc.queryForObject("select count(*) from satiety_logs where meal_id = ?", Integer.class,
                r.mealId())).isZero();
    }

    @Test
    void foods_meal_is_review_required_with_user_items_and_summary() {
        UUID user = user();
        String egg = foodRef("계란말이");
        String banana = foodRef("바나나");
        String kimbap = foodRef("김밥");
        long tasksBefore = jdbc.queryForObject("select count(*) from task_queue", Long.class);

        MealCreated r = service.createFromFoods(user, MealType.BREAKFAST, at("2026-09-23T08:00:00+09:00"), 70,
                List.of(new SelectedFood(egg, "계란말이", new BigDecimal("120"), "g"),
                        new SelectedFood(banana, "바나나", new BigDecimal("100.50"), "g"),
                        new SelectedFood(kimbap, "김밥", new BigDecimal("2"), "줄")));

        assertThat(r.status()).isEqualTo(MealStatus.REVIEW_REQUIRED);
        assertThat(r.steps()).isEqualTo(MealEditing.steps(MealStatus.REVIEW_REQUIRED, false, false));
        assertThat(r.pollIntervalMs()).isNull();
        assertThat(r.timeoutMs()).isNull();

        Map<String, Object> meal = jdbc.queryForMap(
                "select image_key, raw_text, status::text as s, skipped from meals where id = ?", r.mealId());
        assertThat(meal.get("image_key")).isNull();
        assertThat(meal.get("raw_text")).isEqualTo("계란말이 120g, 바나나 100.5g, 김밥 2줄");
        assertThat(meal.get("s")).isEqualTo("REVIEW_REQUIRED");
        assertThat(meal.get("skipped")).isEqualTo(false);

        List<Map<String, Object>> items = jdbc.queryForList("select food_ref_id, original_food_name, display_name,"
                + " source::text as src, confirmed_amount, confirmed_unit, confirmed_amount_g, confidence"
                + " from meal_items where meal_id = ? order by confirmed_amount desc", r.mealId());
        assertThat(items).hasSize(3);
        assertThat(items).allSatisfy(i -> {
            assertThat(i.get("src")).isEqualTo("USER");
            assertThat(i.get("confidence")).isNull();
            assertThat(i.get("original_food_name")).isEqualTo(i.get("display_name"));
        });
        assertThat(items.get(0).get("food_ref_id")).isEqualTo(egg);
        assertThat(items.get(0).get("display_name")).isEqualTo("계란말이");
        assertThat((BigDecimal) items.get(0).get("confirmed_amount")).isEqualByComparingTo("120");
        assertThat(items.get(0).get("confirmed_unit")).isEqualTo("g");
        assertThat((BigDecimal) items.get(0).get("confirmed_amount_g")).isEqualByComparingTo("120");
        assertThat((BigDecimal) items.get(1).get("confirmed_amount_g")).isEqualByComparingTo("100.5");
        // g 로 못 옮기는 단위는 환산값을 지어내지 않는다
        assertThat(items.get(2).get("confirmed_unit")).isEqualTo("줄");
        assertThat(items.get(2).get("confirmed_amount_g")).isNull();

        assertThat(jdbc.queryForObject("select satiety_before from satiety_logs where meal_id = ?", Integer.class,
                r.mealId())).isEqualTo(70);
        // 분석을 거치지 않는다 — 큐에 아무것도 넣지 않는다
        assertThat(jdbc.queryForObject("select count(*) from task_queue", Long.class)).isEqualTo(tasksBefore);
    }

    @Test
    void skipped_meal_is_evaluated_with_feedback_task() {
        UUID user = userWithMedication(DrugName.WEGOVY, "0.5", MedicationStage.INITIAL);

        MealCreated r = service.createSkipped(user, MealType.DINNER, at("2026-09-23T19:00:00+09:00"));

        assertThat(r.status()).isEqualTo(MealStatus.EVALUATED);
        assertThat(r.steps()).isEmpty();
        assertThat(r.pollIntervalMs()).isNull();
        assertThat(r.timeoutMs()).isNull();

        Map<String, Object> meal = jdbc.queryForMap(
                "select image_key, raw_text, status::text as s, skipped, total_kcal from meals where id = ?", r.mealId());
        assertThat(meal.get("image_key")).isNull();
        assertThat(meal.get("raw_text")).isNull();
        assertThat(meal.get("s")).isEqualTo("EVALUATED");
        assertThat(meal.get("skipped")).isEqualTo(true);
        assertThat(meal.get("total_kcal")).isNull();
        assertThat(snapshotOf(r.mealId()).get("stage")).isEqualTo("INITIAL");

        Map<String, Object> task = jdbc.queryForMap(
                "select type, payload::text as p from task_queue where payload->>'mealId' = ?", r.mealId().toString());
        assertThat(task.get("type")).isEqualTo("feedback.meal");
        JsonNode payload = JSON.readTree((String) task.get("p"));
        assertThat(payload.propertyNames()).containsExactly("mealId");
        assertThat(jdbc.queryForObject("select count(*) from satiety_logs where meal_id = ?", Integer.class,
                r.mealId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from qqs_evaluations where meal_id = ?", Integer.class,
                r.mealId())).isZero();
    }

    @Test
    void enqueue_failure_rolls_back_meal() {
        UUID ghost = UUID.randomUUID();
        long tasksBefore = jdbc.queryForObject("select count(*) from task_queue", Long.class);

        assertThatThrownBy(() -> service.createPhotoMeal(ghost, MealType.LUNCH, at("2026-09-23T12:30:00+09:00"),
                "meals/x.jpg", 10)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> service.createSkipped(ghost, MealType.LUNCH, at("2026-09-23T12:30:00+09:00")))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("select count(*) from meals where user_id = ?", Integer.class, ghost)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from medication_snapshots where user_id = ?", Integer.class,
                ghost)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from task_queue", Long.class)).isEqualTo(tasksBefore);
    }
}
