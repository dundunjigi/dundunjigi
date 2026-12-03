package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.time.PythonIsoFormat;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.UserService;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * services.meal.add_item · update_items · get_nutrition_target · set_item_nutrition · delete_item. 정본 Python 테스트
 * test_meal_items_api.py · test_meal_items_update_api.py · test_meal_items_delete_api.py ·
 * test_meal_items_nutrition_api.py 의 서비스 몫.
 */
class MealServiceEditTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MealService service;
    @Autowired UserService users;
    @Autowired JdbcTemplate jdbc;
    @Autowired MealRepository meals;
    @Autowired MealItemRepository mealItems;
    @Autowired PlatformTransactionManager txManager;
    private final List<String> foodRefIds = new ArrayList<>();

    @AfterEach
    void removeFoodFixtures() {
        for (String id : foodRefIds) {
            jdbc.update("delete from meal_items where food_ref_id = ?", id);
            jdbc.update("delete from food_refs where id = ?", id);
        }
    }

    UUID user() {
        return users.createProfile(new ProfileCreateRequest(
                "e", new BigDecimal("170"), new BigDecimal("70"), new BigDecimal("600"))).userId();
    }

    /** 사진 끼니를 만들고 상태를 바로 옮긴다 (make_meal). */
    UUID meal(UUID user, MealStatus status, boolean recalculation) {
        UUID id = service.createPhotoMeal(user, MealType.LUNCH,
                PythonIsoFormat.parse("2026-09-01T12:00:00+09:00").orElseThrow(), "meals/x.jpg", null).mealId();
        jdbc.update("update meals set status = ?::meal_status, is_recalculation = ? where id = ?",
                status.name(), recalculation, id);
        return id;
    }

    UUID meal(UUID user) {
        return meal(user, MealStatus.REVIEW_REQUIRED, false);
    }

    /** make_meal_item 기본값 — AI 가 "참치김밥 250g" 으로 인식, confidence 0.620. */
    UUID modelItem(UUID meal, String name, String amount, String unit, String amountG, String confidence,
                   String foodRefId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into meal_items (id, meal_id, food_ref_id, original_food_name, display_name, estimated_amount,
                                        estimated_unit, estimated_amount_g, confidence, source)
                values (?, ?, ?, ?, ?, ?::numeric, ?, ?::numeric, ?::numeric, 'MODEL'::meal_item_source)""",
                id, meal, foodRefId, name, name, amount, unit, amountG, confidence);
        return id;
    }

    UUID modelItem(UUID meal, String name) {
        return modelItem(meal, name, "250.00", "g", "250.00", "0.620", null);
    }

    UUID userItem(UUID meal, String name, String amount, String unit, String amountG) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into meal_items (id, meal_id, original_food_name, display_name, confirmed_amount,
                                        confirmed_unit, confirmed_amount_g, source)
                values (?, ?, ?, ?, ?::numeric, ?, ?::numeric, 'USER'::meal_item_source)""",
                id, meal, name, name, amount, unit, amountG);
        return id;
    }

    String foodRef(String name) {
        String id = "MSET_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                insert into food_refs (id, name, category, serving_size, calories, protein_g, fat_g, carbohydrate_g,
                                       fiber_g, sodium_mg, dataset_version)
                values (?, ?, 'GENERAL'::food_category, 100, 50, 3, 1.5, 4, 0.5, 600, 'test')""", id, name);
        foodRefIds.add(id);
        return id;
    }

    void manual(UUID item, String kcal) {
        jdbc.update("update meal_items set manual_kcal = ?::numeric, manual_protein_g = 1 where id = ?", kcal, item);
    }

    void evaluateWithTotals(UUID meal) {
        jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                + " satiety_score) values (?, ?, 'TITRATION'::medication_stage, 50, 50, 50)", UUID.randomUUID(), meal);
        jdbc.update("update meals set status = 'EVALUATED'::meal_status, total_kcal = 500, total_protein_g = 20,"
                + " total_fat_g = 10, total_carb_g = 60, total_fiber_g = 5, total_sodium_mg = 900 where id = ?", meal);
    }

    Map<String, Object> mealRow(UUID meal) {
        return jdbc.queryForMap("select status::text as status, is_recalculation, total_kcal, total_protein_g,"
                + " total_fat_g, total_carb_g, total_fiber_g, total_sodium_mg from meals where id = ?", meal);
    }

    Map<String, Object> itemRow(UUID item) {
        return jdbc.queryForMap("select * from meal_items where id = ?", item);
    }

    int evaluations(UUID meal) {
        return jdbc.queryForObject("select count(*) from qqs_evaluations where meal_id = ?", Integer.class, meal);
    }

    List<Map<String, Object>> corrections(UUID item) {
        return jdbc.queryForList("select original_value::text as o, corrected_value::text as c from user_corrections"
                + " where meal_item_id = ? order by corrected_at", item);
    }

    static ResolvedItemUpdate edit(UUID item, String name, String amount, String unit, String amountG,
                                   String foodRefId) {
        return new ResolvedItemUpdate(item, name, new BigDecimal(amount), unit,
                amountG == null ? null : new BigDecimal(amountG), foodRefId);
    }

    void assertRecalculating(UUID meal) {
        Map<String, Object> row = mealRow(meal);
        assertThat(row.get("status")).isEqualTo("ANALYZING");
        assertThat(row.get("is_recalculation")).isEqualTo(true);
        assertThat(row.get("total_kcal")).isNull();
        assertThat(row.get("total_protein_g")).isNull();
        assertThat(row.get("total_fat_g")).isNull();
        assertThat(row.get("total_carb_g")).isNull();
        assertThat(row.get("total_fiber_g")).isNull();
        assertThat(row.get("total_sodium_mg")).isNull();
        assertThat(evaluations(meal)).isZero();
    }

    static final NutritionInfo SOME = new NutritionInfo(120.0, 3.0, 1.5, 4.0, 0.5, 600.0);

    // ---------- 관문 (_editable_meal) — 네 경로가 같다 ----------

    @Test
    void add_to_unknown_or_other_users_or_deleted_meal_is_not_found() {
        UUID user = user();
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> service.addItem(user, unknown, "a", new BigDecimal("1.00"), "g", null, null, null))
                .isInstanceOf(MealNotFoundException.class)
                .hasMessage("meal " + unknown + " 를 찾을 수 없습니다.");

        UUID others = meal(user());
        assertThatThrownBy(() -> service.addItem(user, others, "a", new BigDecimal("1.00"), "g", null, null, null))
                .isInstanceOf(MealNotFoundException.class)
                .hasMessage("meal " + others + " 를 찾을 수 없습니다.");

        UUID deleted = meal(user);
        jdbc.update("update meals set deleted_at = now() where id = ?", deleted);
        assertThatThrownBy(() -> service.deleteItem(user, deleted, UUID.randomUUID()))
                .isInstanceOf(MealNotFoundException.class);
        assertThatThrownBy(() -> service.updateItems(user, deleted, List.of()))
                .isInstanceOf(MealNotFoundException.class);
        assertThatThrownBy(() -> service.nutritionTarget(user, deleted, UUID.randomUUID()))
                .isInstanceOf(MealNotFoundException.class);
    }

    @Test
    void not_editable_states_are_conflicts_with_python_messages() {
        UUID user = user();
        for (MealStatus status : List.of(MealStatus.ANALYZING, MealStatus.FAILED)) {
            UUID meal = meal(user, status, false);
            assertThatThrownBy(() -> service.addItem(user, meal, "a", new BigDecimal("1.00"), "g", null, null, null))
                    .isInstanceOf(MealNotEditableException.class)
                    .hasMessage(status.name() + " 상태의 식사는 음식을 고칠 수 없습니다.");
            assertThat(jdbc.queryForObject("select count(*) from meal_items where meal_id = ?", Integer.class, meal))
                    .isZero();
        }
        UUID skipped = service.createSkipped(user, MealType.DINNER,
                PythonIsoFormat.parse("2026-09-01T19:00:00+09:00").orElseThrow()).mealId();
        assertThatThrownBy(() -> service.deleteItem(user, skipped, UUID.randomUUID()))
                .isInstanceOf(MealNotEditableException.class)
                .hasMessage("식사 안 함으로 기록한 끼니는 음식을 고칠 수 없습니다. 지우고 다시 등록해 주세요.");
    }

    @Test
    void user_can_keep_editing_while_recalculation_is_pending() {
        UUID user = user();
        UUID meal = meal(user, MealStatus.ANALYZING, true);
        MealItemCreated created = service.addItem(user, meal, "미역국", new BigDecimal("200.00"), "g",
                new BigDecimal("200.00"), null, null);
        assertThat(created.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(created.isRecalculation()).isTrue();
    }

    // ---------- add ----------

    @Test
    void add_item_to_evaluated_meal_marks_recalculation_and_drops_scores() {
        UUID user = user();
        UUID meal = meal(user);
        evaluateWithTotals(meal);
        String ref = foodRef("미역국");

        MealItemCreated created = service.addItem(user, meal, "미역국", new BigDecimal("200.00"), "g",
                new BigDecimal("200.00"), ref, SOME);

        assertThat(created.matched()).isTrue();
        assertThat(created.nutrition()).isEqualTo(SOME);
        assertThat(created.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(created.isRecalculation()).isTrue();
        assertRecalculating(meal);

        Map<String, Object> row = itemRow(created.itemId());
        assertThat(row.get("meal_id")).isEqualTo(meal);
        assertThat(row.get("source").toString()).isEqualTo("USER");
        assertThat(row.get("original_food_name")).isEqualTo("미역국");
        assertThat(row.get("display_name")).isEqualTo("미역국");
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("confirmed_amount")).isEqualTo(new BigDecimal("200.00"));
        assertThat(row.get("confirmed_unit")).isEqualTo("g");
        assertThat(row.get("confirmed_amount_g")).isEqualTo(new BigDecimal("200.00"));
        assertThat(row.get("confidence")).isNull();
        assertThat(row.get("estimated_amount")).isNull();
    }

    @Test
    void add_item_without_nutrition_is_not_matched_but_keeps_the_link() {
        UUID user = user();
        UUID meal = meal(user);
        String ref = foodRef("계란");
        MealItemCreated created = service.addItem(user, meal, "계란", new BigDecimal("2.00"), "개", null, ref, null);
        assertThat(created.matched()).isFalse();
        assertThat(created.nutrition()).isNull();
        Map<String, Object> row = itemRow(created.itemId());
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("confirmed_amount_g")).isNull();
        assertThat(row.get("confirmed_amount")).isEqualTo(new BigDecimal("2.00"));
        assertThat(row.get("confirmed_unit")).isEqualTo("개");
    }

    // ---------- update ----------

    @Test
    void update_returns_recalculating_status_with_steps() {
        UUID user = user();
        UUID meal = meal(user);
        evaluateWithTotals(meal);
        UUID item = modelItem(meal, "참치김밥");

        MealItemsUpdated updated = service.updateItems(user, meal,
                List.of(edit(item, "참치김밥", "220.00", "g", "220.00", null)));

        assertThat(updated.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(updated.isRecalculation()).isTrue();
        assertThat(updated.steps()).isEqualTo(MealEditing.RECALCULATION_STEPS);
        assertRecalculating(meal);
        assertThat(itemRow(item).get("confirmed_amount_g")).isEqualTo(new BigDecimal("220.00"));
    }

    @Test
    void unknown_item_id_leaves_every_item_untouched_and_lists_all_missing_ids() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "참치김밥");
        UUID otherMealItem = modelItem(meal(user), "김밥");
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.updateItems(user, meal, List.of(
                edit(item, "새이름", "100.00", "g", "100.00", null),
                edit(unknown, "a", "1.00", "g", "1.00", null),
                edit(otherMealItem, "b", "1.00", "g", "1.00", null))))
                .isInstanceOf(MealItemNotFoundException.class)
                .hasMessage("item " + unknown + ", " + otherMealItem + " 는 이 식사의 항목이 아닙니다.");

        Map<String, Object> row = itemRow(item);
        assertThat(row.get("display_name")).isEqualTo("참치김밥");
        assertThat(row.get("confirmed_amount")).isNull();
        assertThat(corrections(item)).isEmpty();
        assertThat(mealRow(meal).get("status")).isEqualTo("REVIEW_REQUIRED");
    }

    @Test
    void single_missing_id_message() {
        UUID user = user();
        UUID meal = meal(user);
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> service.updateItems(user, meal, List.of(edit(unknown, "a", "1.00", "g", null, null))))
                .isInstanceOf(MealItemNotFoundException.class)
                .hasMessage("item " + unknown + " 는 이 식사의 항목이 아닙니다.");
    }

    @Test
    void same_name_with_a_link_keeps_the_link() {
        UUID user = user();
        UUID meal = meal(user);
        String kept = foodRef("참치김밥");
        String other = foodRef("참치김밥2");
        UUID item = modelItem(meal, "참치김밥", "250.00", "g", "250.00", "0.620", kept);

        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "180.00", "g", "180.00", other)));

        Map<String, Object> row = itemRow(item);
        assertThat(row.get("food_ref_id")).isEqualTo(kept);
        assertThat(row.get("confidence")).isEqualTo(new BigDecimal("0.620"));
    }

    @Test
    void same_name_without_a_link_takes_the_new_match() {
        UUID user = user();
        UUID meal = meal(user);
        String ref = foodRef("참치김밥");
        UUID item = modelItem(meal, "참치김밥");
        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "180.00", "g", "180.00", ref)));
        assertThat(itemRow(item).get("food_ref_id")).isEqualTo(ref);
    }

    @Test
    void rename_rematches_and_clears_confidence() {
        UUID user = user();
        UUID meal = meal(user);
        String old = foodRef("김밥");
        UUID item = modelItem(meal, "김밥", "250.00", "g", "250.00", "0.850", old);

        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "250.00", "g", "250.00", null)));

        Map<String, Object> row = itemRow(item);
        assertThat(row.get("display_name")).isEqualTo("참치김밥");
        assertThat(row.get("original_food_name")).isEqualTo("김밥");
        assertThat(row.get("food_ref_id")).isNull();
        assertThat(row.get("confidence")).isNull();
    }

    @Test
    void trailing_whitespace_in_the_stored_name_is_not_a_rename() {
        UUID user = user();
        UUID meal = meal(user);
        String ref = foodRef("참치김밥");
        UUID item = modelItem(meal, "참치김밥 ", "250.00", "g", "250.00", "0.620", ref);
        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "250.00", "g", "250.00", null)));
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("confidence")).isEqualTo(new BigDecimal("0.620"));
        assertThat(corrections(item)).isEmpty();
    }

    @Test
    void correction_json_has_python_keys_and_decimal_text() throws Exception {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "김밥", "250.00", "g", "250.00", "0.850", null);

        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "220.00", "g", "220.00", null)));

        List<Map<String, Object>> rows = corrections(item);
        assertThat(rows).hasSize(1);
        JsonNode before = JSON.readTree((String) rows.get(0).get("o"));
        JsonNode after = JSON.readTree((String) rows.get(0).get("c"));
        assertThat(before).isEqualTo(JSON.readTree(
                "{\"displayName\":\"김밥\",\"amountG\":\"250.00\",\"confidence\":\"0.850\",\"amount\":\"250.00\","
                        + "\"unit\":\"g\"}"));
        assertThat(after).isEqualTo(JSON.readTree(
                "{\"displayName\":\"참치김밥\",\"amountG\":\"220.00\",\"amount\":\"220.00\",\"unit\":\"g\"}"));
    }

    @Test
    void null_values_stay_as_json_null_keys() throws Exception {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, null, null);

        service.updateItems(user, meal, List.of(edit(item, "계란", "3.00", "개", null, null)));

        JsonNode before = JSON.readTree((String) corrections(item).get(0).get("o"));
        JsonNode after = JSON.readTree((String) corrections(item).get(0).get("c"));
        assertThat(before.has("amountG")).isTrue();
        assertThat(before.get("amountG").isNull()).isTrue();
        assertThat(before.get("confidence").isNull()).isTrue();
        assertThat(before.get("amount").asString()).isEqualTo("2.00");
        assertThat(after.get("amountG").isNull()).isTrue();
        assertThat(after.get("amount").asString()).isEqualTo("3.00");
        assertThat(after.get("unit").asString()).isEqualTo("개");
    }

    @Test
    void resending_two_pieces_is_no_correction_and_keeps_manual() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, "0.620", null);
        manual(item, "150");

        // 저장된 2.00 과 요청의 2 는 같은 양이다
        service.updateItems(user, meal, List.of(edit(item, "계란", "2", "개", null, null)));

        assertThat(corrections(item)).isEmpty();
        assertThat(itemRow(item).get("manual_kcal")).isEqualTo(new BigDecimal("150.000"));
        assertThat(itemRow(item).get("confirmed_amount")).isEqualTo(new BigDecimal("2.00"));
    }

    @Test
    void two_to_three_pieces_is_one_correction_and_clears_manual() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, "0.620", null);
        manual(item, "150");

        service.updateItems(user, meal, List.of(edit(item, "계란", "3.00", "개", null, null)));

        assertThat(corrections(item)).hasSize(1);
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("manual_kcal")).isNull();
        assertThat(row.get("manual_protein_g")).isNull();
    }

    @Test
    void ml_to_g_is_a_correction_even_though_grams_match() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "우유", "250.00", "ml", "250.00", "0.900", null);
        service.updateItems(user, meal, List.of(edit(item, "우유", "250.00", "g", "250.00", null)));
        assertThat(corrections(item)).hasSize(1);
    }

    @Test
    void same_unit_spelled_differently_is_not_a_correction() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "우유", "250.00", "ml", "250.00", "0.900", null);
        service.updateItems(user, meal, List.of(edit(item, "우유", "250", "mL", "250", null)));
        assertThat(corrections(item)).isEmpty();
    }

    @Test
    void user_added_item_records_no_correction_but_clears_manual() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = userItem(meal, "미역국", "200.00", "g", "200.00");
        manual(item, "80");
        service.updateItems(user, meal, List.of(edit(item, "미역국", "150.00", "g", "150.00", null)));
        assertThat(corrections(item)).isEmpty();
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("confirmed_amount_g")).isEqualTo(new BigDecimal("150.00"));
        assertThat(row.get("manual_kcal")).isNull();
    }

    @Test
    void second_edit_chains_from_the_first_edit() throws Exception {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, "0.620", null);
        service.updateItems(user, meal, List.of(edit(item, "계란", "3.00", "개", null, null)));
        // 같은 3개 재전송 — confirmed_amount 가 센티넬이라 AI 추정값(2개)으로 돌아가지 않는다
        service.updateItems(user, meal, List.of(edit(item, "계란", "3", "개", null, null)));
        service.updateItems(user, meal, List.of(edit(item, "계란", "4.00", "개", null, null)));

        List<Map<String, Object>> rows = corrections(item);
        assertThat(rows).hasSize(2);
        assertThat(JSON.readTree((String) rows.get(1).get("o")).get("amount").asString()).isEqualTo("3.00");
    }

    // ---------- delete ----------

    @Test
    void delete_last_item_marks_recalculation() {
        UUID user = user();
        UUID meal = meal(user);
        evaluateWithTotals(meal);
        UUID item = modelItem(meal, "참치김밥");

        MealItemDeleted deleted = service.deleteItem(user, meal, item);

        assertThat(deleted.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(deleted.isRecalculation()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from meal_items where meal_id = ?", Integer.class, meal))
                .isZero();
        // 삭제 뒤에 고친 Meal 이 커밋됐다 — deleteInMeal 이 영속성 컨텍스트를 비우지 않는다
        assertRecalculating(meal);
    }

    @Test
    void delete_leaves_other_items_and_takes_corrections_with_it() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "김밥");
        UUID kept = modelItem(meal, "라면");
        service.updateItems(user, meal, List.of(edit(item, "참치김밥", "250.00", "g", "250.00", null)));
        assertThat(corrections(item)).hasSize(1);

        service.deleteItem(user, meal, item);

        assertThat(corrections(item)).isEmpty();
        assertThat(jdbc.queryForList("select id from meal_items where meal_id = ?", UUID.class, meal))
                .containsExactly(kept);
    }

    @Test
    void delete_of_another_meals_item_or_twice_is_not_found_and_leaves_meal_untouched() {
        UUID user = user();
        UUID meal = meal(user);
        UUID otherItem = modelItem(meal(user), "김밥");
        assertThatThrownBy(() -> service.deleteItem(user, meal, otherItem))
                .isInstanceOf(MealItemNotFoundException.class)
                .hasMessage("item " + otherItem + " 는 이 식사의 항목이 아닙니다.");
        assertThat(itemRow(otherItem)).isNotNull();
        assertThat(mealRow(meal).get("status")).isEqualTo("REVIEW_REQUIRED");

        UUID item = modelItem(meal, "라면");
        service.deleteItem(user, meal, item);
        assertThatThrownBy(() -> service.deleteItem(user, meal, item))
                .isInstanceOf(MealItemNotFoundException.class);
    }

    /** Task 2 에서 미룬 가드 — 같은 트랜잭션에서 앞뒤로 고친 엔티티가 벌크 DELETE 뒤에도 커밋된다. */
    @Test
    void delete_in_meal_does_not_detach_entities_edited_in_the_same_transaction() {
        UUID user = user();
        UUID meal = meal(user);
        UUID edited = modelItem(meal, "김밥");
        UUID gone = modelItem(meal, "라면");

        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            Meal m = meals.findOwned(user, meal).orElseThrow();
            MealItem before = mealItems.findByMealIdAndId(meal, edited).orElseThrow();
            before.setDisplayName("참치김밥");
            assertThat(mealItems.deleteInMeal(meal, gone)).isEqualTo(1);
            m.markRecalculating();
            before.setFoodRefId(null);
            before.clearManual();
            before.applyUserEdit("참치김밥", new BigDecimal("1.00"), "개", null, null, null);
        });

        assertThat(mealRow(meal).get("status")).isEqualTo("ANALYZING");
        assertThat(itemRow(edited).get("display_name")).isEqualTo("참치김밥");
        assertThat(itemRow(edited).get("confirmed_unit")).isEqualTo("개");
        assertThat(jdbc.queryForObject("select count(*) from meal_items where id = ?", Integer.class, gone)).isZero();
    }

    // ---------- nutrition ----------

    @Test
    void nutrition_target_carries_resolved_grams() {
        UUID user = user();
        UUID meal = meal(user);
        UUID ai = modelItem(meal, "참치김밥");
        assertThat(service.nutritionTarget(user, meal, ai))
                .isEqualTo(new NutritionTarget(meal, ai, new BigDecimal("250.00")));
        UUID pieces = userItem(meal, "계란", "2.00", "개", null);
        assertThat(service.nutritionTarget(user, meal, pieces).amountG()).isNull();

        UUID otherItem = modelItem(meal(user), "김밥");
        assertThatThrownBy(() -> service.nutritionTarget(user, meal, otherItem))
                .isInstanceOf(MealItemNotFoundException.class)
                .hasMessage("item " + otherItem + " 는 이 식사의 항목이 아닙니다.");
        assertThatThrownBy(() -> service.nutritionTarget(user, meal(user, MealStatus.ANALYZING, false), ai))
                .isInstanceOf(MealNotEditableException.class);
    }

    @Test
    void picking_a_scalable_candidate_renames_links_and_clears_manual() {
        UUID user = user();
        UUID meal = meal(user);
        evaluateWithTotals(meal);
        UUID item = modelItem(meal, "참치김밥");
        manual(item, "999");
        String ref = foodRef("김밥(참치)");
        NutritionTarget target = service.nutritionTarget(user, meal, item);

        NutritionUpdated updated = service.setItemNutrition(user, target, ref, "김밥(참치)", null, SOME);

        assertThat(updated.itemId()).isEqualTo(item);
        assertThat(updated.matched()).isTrue();
        assertThat(updated.nutritionSource()).isEqualTo("PUBLIC_DB");
        assertThat(updated.nutrition()).isEqualTo(SOME);
        assertThat(updated.status()).isEqualTo(MealStatus.ANALYZING);
        assertThat(updated.isRecalculation()).isTrue();
        assertRecalculating(meal);
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("display_name")).isEqualTo("김밥(참치)");
        assertThat(row.get("original_food_name")).isEqualTo("참치김밥");
        assertThat(row.get("manual_kcal")).isNull();
        assertThat(row.get("manual_protein_g")).isNull();
    }

    @Test
    void picking_an_unscalable_candidate_keeps_manual() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, "0.620", null);
        manual(item, "150");
        String ref = foodRef("달걀");
        NutritionTarget target = service.nutritionTarget(user, meal, item);

        NutritionUpdated updated = service.setItemNutrition(user, target, ref, "달걀", null, null);

        // 직접 입력이 남아 있으니 그 값이 나간다 (item_nutrition 규칙)
        assertThat(updated.matched()).isTrue();
        assertThat(updated.nutritionSource()).isEqualTo("USER_INPUT");
        assertThat(updated.nutrition()).isEqualTo(new NutritionInfo(150.0, 1.0, null, null, null, null));
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("manual_kcal")).isEqualTo(new BigDecimal("150.000"));
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("display_name")).isEqualTo("달걀");
    }

    @Test
    void picking_an_unscalable_candidate_without_manual_is_not_matched() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "계란", "2.00", "개", null, "0.620", null);
        String ref = foodRef("달걀");
        NutritionUpdated updated = service.setItemNutrition(user, service.nutritionTarget(user, meal, item), ref,
                "달걀", null, null);
        assertThat(updated.matched()).isFalse();
        assertThat(updated.nutritionSource()).isNull();
        assertThat(updated.nutrition()).isNull();
        assertThat(updated.status()).isEqualTo(MealStatus.ANALYZING);
    }

    @Test
    void manual_input_keeps_link_and_name_and_returns_request_values() {
        UUID user = user();
        UUID meal = meal(user);
        String ref = foodRef("참치김밥");
        UUID item = modelItem(meal, "참치김밥", "250.00", "g", "250.00", "0.620", ref);
        ManualNutrition manual = new ManualNutrition(new BigDecimal("420.5"), new BigDecimal("12"), null, null,
                null, new BigDecimal("0.1234"));

        NutritionUpdated updated = service.setItemNutrition(user, service.nutritionTarget(user, meal, item), null,
                null, manual, null);

        assertThat(updated.matched()).isTrue();
        assertThat(updated.nutritionSource()).isEqualTo("USER_INPUT");
        // 저장 전 요청값 — DB 는 0.123 으로 반올림하지만 응답은 요청 Decimal 을 float 로 (Python 과 같다)
        assertThat(updated.nutrition()).isEqualTo(new NutritionInfo(420.5, 12.0, null, null, null, 0.1234));
        Map<String, Object> row = itemRow(item);
        assertThat(row.get("food_ref_id")).isEqualTo(ref);
        assertThat(row.get("display_name")).isEqualTo("참치김밥");
        assertThat(row.get("manual_kcal")).isEqualTo(new BigDecimal("420.500"));
        assertThat(row.get("manual_fat_g")).isNull();
        assertThat(row.get("manual_sodium_mg")).isEqualTo(new BigDecimal("0.123"));
        assertRecalculating(meal);
    }

    @Test
    void item_removed_between_the_two_transactions_is_not_found() {
        UUID user = user();
        UUID meal = meal(user);
        UUID item = modelItem(meal, "참치김밥");
        NutritionTarget target = service.nutritionTarget(user, meal, item);
        jdbc.update("delete from meal_items where id = ?", item);
        assertThatThrownBy(() -> service.setItemNutrition(user, target, null, null,
                new ManualNutrition(BigDecimal.ONE, null, null, null, null, null), null))
                .isInstanceOf(MealItemNotFoundException.class)
                .hasMessage("item " + item + " 는 이 식사의 항목이 아닙니다.");
        assertThat(mealRow(meal).get("status")).isEqualTo("REVIEW_REQUIRED");
    }
}
