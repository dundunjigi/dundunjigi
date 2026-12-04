package com.dundunjigi.be.repository;

import com.dundunjigi.be.core.text.PythonStrings;
import com.dundunjigi.be.domain.feedback.FeedbackSuggestion.Nutrient;
import com.dundunjigi.be.domain.feedback.FeedbackTask;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.feedback.StoredSuggestion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read and edit stored meal feedback. Matches backend/app/crud/feedback.py. */
@Repository
public class MealFeedbackRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public MealFeedbackRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public Optional<StoredFeedback> findByMeal(UUID mealId) {
        return jdbc.query("""
                select body, reasoning, suggestions, safety_status
                from meal_feedbacks where meal_id = ?
                """, (rs, index) -> {
                    String json = rs.getString("suggestions");
                    return new StoredFeedback(rs.getString("body"), rs.getString("reasoning"),
                            json == null ? null : JSON.readTree(json),
                            SafetyStatus.valueOf(rs.getString("safety_status")));
                }, mealId).stream().findFirst();
    }

    /**
     * 지금 사용자에게 보여 줘도 되는 추천 ({@code services/chat.py::showable_suggestions}). 끼니 피드백 화면이 내용을 싣는
     * 조건과 같다 — SAFE 이고 본문이 있을 때만. 새 대화(A-1)와 답변 생성({@code chat.reply})이 함께 쓴다.
     */
    public List<StoredSuggestion> showableSuggestions(UUID mealId) {
        return findByMeal(mealId)
                .filter(row -> row.safetyStatus() == SafetyStatus.SAFE && row.hasText())
                .map(row -> StoredSuggestion.parseAll(row.suggestions()))
                .orElse(List.of());
    }

    public void invalidateByMeal(UUID mealId) {
        jdbc.update("""
                update meal_feedbacks
                set body = null, reasoning = null, suggestions = null, safety_status = 'REVIEW_REQUIRED'
                where meal_id = ?
                """, mealId);
    }

    public void replaceSuggestions(UUID mealId, JsonNode suggestions) {
        jdbc.update("update meal_feedbacks set suggestions = ?::jsonb where meal_id = ?",
                JSON.writeValueAsString(suggestions), mealId);
    }

    public Optional<FeedbackJob> latestTask(UUID mealId) {
        return jdbc.query("""
                select status, created_at from task_queue
                where type = ? and payload ->> 'mealId' = ?
                order by created_at desc limit 1
                """, (rs, index) -> new FeedbackJob(TaskStatus.valueOf(rs.getString("status")),
                        rs.getObject("created_at", OffsetDateTime.class)), FeedbackTask.TYPE, mealId.toString())
                .stream().findFirst();
    }

    public Optional<FoodCard> findCardForMeal(UUID cardId, UUID userId, UUID mealId) {
        return jdbc.query("""
                select card.food_name, card.advice, card.food_ref_id, message.created_at
                from chat_food_cards card
                join chat_messages message on message.id = card.message_id
                join chat_conversations conversation on conversation.id = message.conversation_id
                where card.id = ? and conversation.user_id = ? and conversation.meal_id = ?
                  and message.status = 'READY' and message.safety_status = 'SAFE'
                """, (rs, index) -> new FoodCard(rs.getString("food_name"), rs.getString("advice"),
                        rs.getString("food_ref_id"), rs.getObject("created_at", OffsetDateTime.class)),
                cardId, userId, mealId).stream().findFirst();
    }

    /** The API shows nutrients per 100 g, keeping the source units and dropping unknown amounts. */
    public Map<String, List<Nutrient>> nutrientsByFoodRef(Collection<String> foodIds) {
        if (foodIds.isEmpty()) {
            return Map.of();
        }
        return namedJdbc.query("""
                select id, (calories * 100 / serving_size)::numeric(18,3) as calories,
                       (protein_g * 100 / serving_size)::numeric(18,3) as protein_g,
                       (fat_g * 100 / serving_size)::numeric(18,3) as fat_g,
                       (carbohydrate_g * 100 / serving_size)::numeric(18,3) as carbohydrate_g,
                       (fiber_g * 100 / serving_size)::numeric(18,3) as fiber_g,
                       (sodium_mg * 100 / serving_size)::numeric(18,3) as sodium_mg
                from food_refs where id in (:ids) and serving_size > 0 and serving_size <> 'NaN'::numeric
                """, Map.of("ids", foodIds), rs -> {
                    Map<String, List<Nutrient>> result = new java.util.HashMap<>();
                    while (rs.next()) {
                        List<Nutrient> nutrients = new ArrayList<>(6);
                        addNutrient(rs, nutrients, "CALORIE", "calories", "kcal");
                        addNutrient(rs, nutrients, "PROTEIN", "protein_g", "g");
                        addNutrient(rs, nutrients, "FAT", "fat_g", "g");
                        addNutrient(rs, nutrients, "CARB", "carbohydrate_g", "g");
                        addNutrient(rs, nutrients, "FIBER", "fiber_g", "g");
                        addNutrient(rs, nutrients, "SODIUM", "sodium_mg", "mg");
                        result.put(rs.getString("id"), nutrients);
                    }
                    return result;
                });
    }

    private static void addNutrient(ResultSet rs, List<Nutrient> nutrients, String code, String column, String unit)
            throws SQLException {
        double amount = rs.getDouble(column);
        if (!rs.wasNull() && Double.isFinite(amount)) {
            nutrients.add(new Nutrient(code, amount, unit));
        }
    }

    public record StoredFeedback(String body, String reasoning, JsonNode suggestions, SafetyStatus safetyStatus) {
        public boolean hasText() {
            return body != null && !PythonStrings.strip(body).isEmpty();
        }
    }

    public record FeedbackJob(TaskStatus status, OffsetDateTime createdAt) {}

    public enum TaskStatus {
        PENDING, PROCESSING, DONE, FAILED
    }

    public record FoodCard(String foodName, String advice, String foodRefId, OffsetDateTime createdAt) {}
}
