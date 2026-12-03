package com.dundunjigi.be.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SatietyLog;
import com.dundunjigi.be.domain.medication.MedicationSnapshot;
import com.dundunjigi.be.domain.meal.UserCorrection;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 새 엔티티가 Alembic 스키마와 맞는지(validate 로 컨텍스트가 뜨는지) · 왕복 저장되는지 본다.
 * 사용자 · 스냅샷은 SQL 로 깐다 (서비스는 Task 7).
 */
class MealEntityMappingTest extends IntegrationTest {

    @Autowired MealRepository meals;
    @Autowired MealItemRepository items;
    @Autowired MedicationSnapshotRepository snapshots;
    @Autowired UserCorrectionRepository corrections;
    @Autowired MealRecalculationRepository recalculation;
    @Autowired TaskEnqueueRepository tasks;
    @Autowired SatietyLogRepository satiety;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx; // 테스트 코드라 ArchUnit 대상 아님 (DO_NOT_INCLUDE_TESTS)

    UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, nickname, baseline_meal_kcal) values (?, 'm', 600)", id);
        return id;
    }

    /** 사용자 · 스냅샷 · 끼니 · 항목 하나를 만들고 (mealId, itemId) 를 돌려준다. */
    UUID[] mealWithItem(UUID user) {
        UUID[] ids = new UUID[2];
        tx.executeWithoutResult(s -> {
            MedicationSnapshot snap = snapshots.save(MedicationSnapshot.of(user, null));
            Meal meal = meals.save(new Meal(user, snap.getId(), MealType.LUNCH,
                    OffsetDateTime.parse("2026-09-23T12:30:00+09:00"), null, "계란 120g", false));
            MealItem item = items.save(MealItem.user(meal.getId(), "계란", new BigDecimal("120.00"), "g",
                    new BigDecimal("120.00"), null));
            ids[0] = meal.getId();
            ids[1] = item.getId();
        });
        return ids;
    }

    @Test
    void meal_and_items_round_trip() {
        UUID user = user();
        UUID mealId = mealWithItem(user)[0];
        assertThat(jdbc.queryForObject("select status::text from meals where id = ?", String.class, mealId)).isEqualTo("ANALYZING");
        assertThat(jdbc.queryForObject("select stage::text from medication_snapshots s join meals m on m.medication_snapshot_id = s.id where m.id = ?", String.class, mealId)).isEqualTo("PRE_DOSE");
        assertThat(jdbc.queryForObject("select source::text || '|' || original_food_name || '|' || confirmed_amount::text || '|' || confirmed_unit from meal_items where meal_id = ?", String.class, mealId))
                .isEqualTo("USER|계란|120.00|g");
        assertThat(meals.findOwned(user, mealId)).isPresent();
        assertThat(meals.findOwned(UUID.randomUUID(), mealId)).isEmpty();
    }

    @Test
    void satiety_log_round_trip() {
        UUID mealId = mealWithItem(user())[0];
        tx.executeWithoutResult(s -> satiety.save(new SatietyLog(mealId, 40, OffsetDateTime.parse("2026-09-23T12:00:00+09:00"))));
        assertThat(jdbc.queryForObject("select satiety_before from satiety_logs where meal_id = ?", Integer.class, mealId)).isEqualTo(40);
    }

    @Test
    void soft_deleted_meal_is_not_owned() {
        UUID user = user();
        UUID mealId = mealWithItem(user)[0];
        assertThat(meals.findOwned(user, mealId)).isPresent();
        jdbc.update("update meals set deleted_at = now() where id = ?", mealId);
        assertThat(meals.findOwned(user, mealId)).isEmpty();
    }

    @Test
    void bulk_delete_removes_corrections_and_returns_zero_second_time() {
        UUID user = user();
        UUID[] ids = mealWithItem(user);
        tx.executeWithoutResult(s -> {
            Map<String, String> before = new LinkedHashMap<>();
            before.put("name", "계란");
            Map<String, String> after = new LinkedHashMap<>();
            after.put("name", "메추리알");
            corrections.save(new UserCorrection(ids[1], before, after));
        });
        assertThat(jdbc.queryForObject("select count(*) from user_corrections where meal_item_id = ?", Integer.class, ids[1])).isEqualTo(1);

        Integer first = tx.execute(s -> items.deleteInMeal(ids[0], ids[1]));
        Integer second = tx.execute(s -> items.deleteInMeal(ids[0], ids[1]));

        assertThat(first).isEqualTo(1);
        assertThat(second).isEqualTo(0);
        assertThat(jdbc.queryForObject("select count(*) from user_corrections where meal_item_id = ?", Integer.class, ids[1])).isEqualTo(0);
        assertThat(jdbc.queryForObject("select count(*) from meal_items where id = ?", Integer.class, ids[1])).isEqualTo(0);
    }

    @Test
    void user_correction_keeps_null_valued_keys() {
        UUID[] ids = mealWithItem(user());
        Map<String, String> before = new LinkedHashMap<>();
        before.put("name", "계란");
        before.put("confidence", null);
        Map<String, String> after = new LinkedHashMap<>();
        after.put("name", "메추리알");
        after.put("confidence", null);
        tx.executeWithoutResult(s -> corrections.save(new UserCorrection(ids[1], before, after)));

        assertThat(jdbc.queryForObject("select original_value::text from user_corrections where meal_item_id = ?", String.class, ids[1]))
                .contains("\"confidence\": null");
        assertThat(jdbc.queryForObject("select jsonb_exists(corrected_value, 'confidence') from user_corrections where meal_item_id = ?", Boolean.class, ids[1]))
                .isTrue();
    }

    @Test
    void enqueue_uses_db_defaults() {
        String marker = UUID.randomUUID().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mealId", marker);
        payload.put("a", 1);
        tx.executeWithoutResult(s -> tasks.enqueue("feedback.meal", payload));

        Map<String, Object> row = jdbc.queryForMap(
                "select status::text as status, attempts, next_run_at is not null as has_next, type, payload::text as payload"
                        + " from task_queue where payload ->> 'mealId' = ?", marker);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(row.get("has_next")).isEqualTo(true);
        assertThat(row.get("type")).isEqualTo("feedback.meal");
        assertThat((String) row.get("payload")).contains("\"mealId\"").contains(marker).contains("\"a\": 1");
    }

    @Test
    void mark_recalculating_writes_only_changed_columns() {
        UUID user = user();
        UUID mealId = mealWithItem(user)[0];
        jdbc.update("update meals set total_kcal = 500, status = 'EVALUATED' where id = ?", mealId);
        jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score, satiety_score) values (gen_random_uuid(), ?, 'PRE_DOSE', 1, 1, 1)", mealId);

        tx.executeWithoutResult(s -> {
            Meal meal = meals.findOwned(user, mealId).orElseThrow();
            // 읽은 뒤 다른 트랜잭션(여기서는 JdbcTemplate 자동 커밋이 아닌 같은 커넥션)이 raw_text 를 바꾼 상황을 흉내 낸다.
            jdbc.update("update meals set raw_text = '다른 곳에서 바꿈' where id = ?", mealId);
            meal.markRecalculating();
            recalculation.deleteEvaluation(mealId);
        });

        Map<String, Object> row = jdbc.queryForMap(
                "select raw_text, status::text as status, is_recalculation, total_kcal from meals where id = ?", mealId);
        assertThat(row.get("raw_text")).isEqualTo("다른 곳에서 바꿈");
        assertThat(row.get("status")).isEqualTo("ANALYZING");
        assertThat(row.get("is_recalculation")).isEqualTo(true);
        assertThat(row.get("total_kcal")).isNull();
        assertThat(jdbc.queryForObject("select count(*) from qqs_evaluations where meal_id = ?", Integer.class, mealId)).isEqualTo(0);
    }
}
