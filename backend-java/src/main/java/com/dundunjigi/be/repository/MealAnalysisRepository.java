package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.MealForAnalysis;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.NewModelItem;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 분석 작업의 식사 · 항목 읽기 쓰기. 정본 backend/app/crud/meal.py 의 {@code get_meal_for_worker} ·
 * {@code lock_meal_for_worker} · {@code delete_model_items} · {@code add_model_item} · {@code set_status}.
 *
 * <p>워커 전용 — 소유자도 삭제 여부도 거르지 않는다. 삭제 여부는 {@link MealForAnalysis#deleted()} 로 호출부가 본다.
 */
@Repository
public class MealAnalysisRepository {

    private static final String SELECT = "SELECT id, status::text AS status, deleted_at IS NOT NULL AS deleted,"
            + " is_recalculation FROM meals WHERE id = ?";

    private final JdbcTemplate jdbc;

    public MealAnalysisRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<MealForAnalysis> find(UUID id) {
        return jdbc.query(SELECT, MealAnalysisRepository::map, id).stream().findFirst();
    }

    /** 행을 {@code FOR UPDATE} 로 잠그고 DB 의 최신 값으로 다시 읽는다 — AI 를 부르는 동안 지워졌을 수 있다. */
    public Optional<MealForAnalysis> lock(UUID id) {
        return jdbc.query(SELECT + " FOR UPDATE", MealAnalysisRepository::map, id).stream().findFirst();
    }

    /** AI 인식 항목만 지운다. {@code source=USER} 는 남긴다. {@code user_corrections} 는 FK ON DELETE CASCADE. */
    public void deleteModelItems(UUID mealId) {
        jdbc.update("DELETE FROM meal_items WHERE meal_id = ? AND source = 'MODEL'", mealId);
    }

    /** {@code confirmed_*} 는 전부 NULL 이다 — 사용자가 확인하기 전이다. */
    public void insertModelItem(UUID mealId, NewModelItem item) {
        jdbc.update("INSERT INTO meal_items (id, meal_id, food_ref_id, original_food_name, display_name,"
                        + " estimated_amount, estimated_unit, estimated_amount_g, confidence, source, raw_ai_result)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'MODEL', ?::jsonb)",
                UUID.randomUUID(), mealId, item.foodRefId(), item.originalFoodName(), item.displayName(),
                item.amount(), item.unit(), item.amountG(), item.confidence(), item.rawAiResultJson());
    }

    /** 항목 교체를 감싸는 SAVEPOINT. 이름이 고정이라 중첩하지 않는다. */
    public void savepoint() {
        jdbc.execute("SAVEPOINT analyze_items");
    }

    public void releaseSavepoint() {
        jdbc.execute("RELEASE SAVEPOINT analyze_items");
    }

    /** aborted 상태를 풀고 SAVEPOINT 이후의 변경만 되돌린다 — 바깥 트랜잭션은 계속 쓸 수 있다. */
    public void rollbackToSavepoint() {
        jdbc.execute("ROLLBACK TO SAVEPOINT analyze_items");
    }

    public void setStatus(UUID mealId, MealStatus status) {
        jdbc.update("UPDATE meals SET status = ?::meal_status WHERE id = ?", status.name(), mealId);
    }

    private static MealForAnalysis map(ResultSet rs, int row) throws SQLException {
        return new MealForAnalysis(rs.getObject("id", UUID.class), MealStatus.valueOf(rs.getString("status")),
                rs.getBoolean("deleted"), rs.getBoolean("is_recalculation"));
    }
}
