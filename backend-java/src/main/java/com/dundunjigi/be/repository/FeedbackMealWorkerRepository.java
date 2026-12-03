package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Queries and atomic upserts for the feedback.meal worker. The queue owns the transaction. */
@Repository
public class FeedbackMealWorkerRepository {

    private static final String MEAL_COLUMNS =
            "id, user_id, medication_snapshot_id, meal_type, eaten_at, status, skipped, deleted_at";
    private final JdbcTemplate jdbc;

    public FeedbackMealWorkerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record MealRow(UUID id, UUID userId, UUID snapshotId, MealType type, OffsetDateTime eatenAt,
                          MealStatus status, boolean skipped, OffsetDateTime deletedAt) {}

    public record Scores(BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {}

    public record Totals(BigDecimal kcal, BigDecimal proteinG, BigDecimal fatG, BigDecimal carbG,
                         BigDecimal fiberG, BigDecimal sodiumMg) {}

    public record EarlierMeal(UUID id, MealType type, boolean skipped, Scores scores, Totals totals) {}

    public record SatietyCheckin(int checkinOffsetHours, int satietyPct) {}

    public record DaySummary(Scores scores, Totals totals) {}

    public Optional<MealRow> findMeal(UUID mealId, boolean lock) {
        String suffix = lock ? " for update" : "";
        return jdbc.query("select " + MEAL_COLUMNS + " from meals where id = ?" + suffix,
                (rs, i) -> new MealRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("medication_snapshot_id", UUID.class), MealType.valueOf(rs.getString("meal_type")),
                        rs.getObject("eaten_at", OffsetDateTime.class), MealStatus.valueOf(rs.getString("status")),
                        rs.getBoolean("skipped"), rs.getObject("deleted_at", OffsetDateTime.class)),
                mealId).stream().findFirst();
    }

    public MedicationStage snapshotStage(UUID snapshotId) {
        return MedicationStage.valueOf(jdbc.queryForObject(
                "select stage::text from medication_snapshots where id = ?", String.class, snapshotId));
    }

    public List<SatietyCheckin> checkins(UUID mealId) {
        return jdbc.query("""
                select checkin_offset_hours, satiety_pct from satiety_checkins
                where meal_id = ?
                order by checkin_offset_hours
                """, (rs, i) -> new SatietyCheckin(rs.getInt(1), rs.getInt(2)), mealId);
    }

    public List<EarlierMeal> earlierMeals(MealRow meal, OffsetDateTime start) {
        return jdbc.query("""
                select m.id, m.meal_type, m.skipped, e.quantity_score, e.quality_score, e.satiety_score,
                       m.total_kcal, m.total_protein_g, m.total_fat_g, m.total_carb_g, m.total_fiber_g, m.total_sodium_mg
                from meals m left join qqs_evaluations e on e.meal_id = m.id
                where m.user_id = ? and m.deleted_at is null and m.status = 'EVALUATED'
                  and m.eaten_at >= ? and (m.eaten_at, m.id) < (?, ?)
                order by m.eaten_at, m.id
                """, (rs, i) -> new EarlierMeal(rs.getObject("id", UUID.class),
                MealType.valueOf(rs.getString("meal_type")), rs.getBoolean("skipped"), scores(rs), totals(rs)),
                meal.userId(), start, meal.eatenAt(), meal.id());
    }

    public boolean hasLaterMeal(MealRow meal, OffsetDateTime end) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from meals
                    where user_id = ? and deleted_at is null and status = 'EVALUATED'
                      and eaten_at < ? and (eaten_at, id) > (?, ?)
                )
                """, Boolean.class, meal.userId(), end, meal.eatenAt(), meal.id()));
    }

    public DaySummary daySummary(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.queryForObject("""
                select avg(e.quantity_score) as quantity_score, avg(e.quality_score) as quality_score,
                       avg(e.satiety_score) as satiety_score,
                       sum(m.total_kcal) as total_kcal, sum(m.total_protein_g) as total_protein_g,
                       sum(m.total_fat_g) as total_fat_g, sum(m.total_carb_g) as total_carb_g,
                       sum(m.total_fiber_g) as total_fiber_g, sum(m.total_sodium_mg) as total_sodium_mg
                from meals m left join qqs_evaluations e on e.meal_id = m.id
                where m.user_id = ? and m.deleted_at is null and m.eaten_at >= ? and m.eaten_at < ?
                """, (rs, i) -> new DaySummary(scores(rs), totals(rs)), userId, start, end);
    }

    public UUID upsertMealFeedback(MealRow meal, String body, String reasoning,
                                   String suggestions, String modelVersion, SafetyStatus safety) {
        return jdbc.queryForObject("""
                insert into meal_feedbacks (id, user_id, meal_id, body, reasoning, suggestions, model_version, safety_status)
                values (?, ?, ?, ?, ?, ?::jsonb, ?, ?::safety_status)
                on conflict (meal_id) do update set
                    body = excluded.body, reasoning = excluded.reasoning, suggestions = excluded.suggestions,
                    model_version = excluded.model_version, safety_status = excluded.safety_status
                returning id
                """, UUID.class, UUID.randomUUID(), meal.userId(), meal.id(), body, reasoning,
                suggestions, modelVersion, safety.name());
    }

    public UUID upsertDailyFeedback(UUID userId, LocalDate date, DaySummary day, String summary,
                                    String modelVersion, SafetyStatus safety, boolean publishSummary) {
        // An unsafe or superseded summary still contributes scores and nutrients, while the prior
        // narrative, model and verdict stay associated with each other.
        String narrativeUpdates = publishSummary
                ? ", summary = excluded.summary, model_version = excluded.model_version, safety_status = excluded.safety_status"
                : "";
        Scores scores = day.scores();
        Totals totals = day.totals();
        return jdbc.queryForObject("""
                insert into daily_feedbacks (id, user_id, feedback_date, quantity_score, quality_score, satiety_score,
                    total_kcal, total_protein_g, total_fat_g, total_carb_g, total_fiber_g, total_sodium_mg,
                    summary, model_version, safety_status)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::safety_status)
                on conflict (user_id, feedback_date) do update set
                    quantity_score = excluded.quantity_score, quality_score = excluded.quality_score,
                    satiety_score = excluded.satiety_score, total_kcal = excluded.total_kcal,
                    total_protein_g = excluded.total_protein_g, total_fat_g = excluded.total_fat_g,
                    total_carb_g = excluded.total_carb_g, total_fiber_g = excluded.total_fiber_g,
                    total_sodium_mg = excluded.total_sodium_mg, updated_at = now()
                """ + narrativeUpdates + " returning id", UUID.class,
                UUID.randomUUID(), userId, date, round(scores.quantity()), round(scores.quality()),
                round(scores.satiety()), totals.kcal(), totals.proteinG(), totals.fatG(), totals.carbG(),
                totals.fiberG(), totals.sodiumMg(), summary, modelVersion, safety.name());
    }

    public void addSource(UUID dailyFeedbackId, UUID mealFeedbackId) {
        jdbc.update("""
                insert into daily_feedback_sources (daily_feedback_id, meal_feedback_id)
                values (?, ?)
                on conflict do nothing
                """, dailyFeedbackId, mealFeedbackId);
    }

    private static Scores scores(ResultSet rs) throws SQLException {
        return new Scores(rs.getBigDecimal("quantity_score"), rs.getBigDecimal("quality_score"),
                rs.getBigDecimal("satiety_score"));
    }

    private static Totals totals(ResultSet rs) throws SQLException {
        return new Totals(rs.getBigDecimal("total_kcal"), rs.getBigDecimal("total_protein_g"),
                rs.getBigDecimal("total_fat_g"), rs.getBigDecimal("total_carb_g"),
                rs.getBigDecimal("total_fiber_g"), rs.getBigDecimal("total_sodium_mg"));
    }

    private static BigDecimal round(BigDecimal score) {
        return score == null ? null : score.setScale(0, RoundingMode.HALF_EVEN);
    }
}
