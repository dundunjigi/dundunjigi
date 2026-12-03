package com.dundunjigi.be.repository;

import static com.dundunjigi.be.repository.MealListQueries.KST_DAY;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealType;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 대시보드 집계. 정본 backend/app/crud/dashboard.py. 평균은 NUMERIC 을 text 로 읽어 {@link BigDecimal} 로 만든다.
 * {@code start} 가 null 이면 하한 없음.
 */
@Repository
public class DashboardQueries {

    private static final String AVERAGES = "avg(e.quantity_score)::text as q, avg(e.quality_score)::text as ql,"
            + " avg(e.satiety_score)::text as s";
    private static final String EVALUATED = " from meals m join qqs_evaluations e on e.meal_id = m.id"
            + " where m.user_id = :userId and m.deleted_at is null";

    public record Averages(BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {}

    /** @param key 날짜(yyyy-MM-dd) · 월(yyyy-MM) · 끼니 종류 */
    public record Grouped(String key, Averages averages) {}

    public record MealTypeRow(MealType mealType, Averages averages) {}

    public record WeightRow(LocalDate date, BigDecimal weightKg) {}

    public record StageRow(MedicationStage stage, LocalDate effectiveFrom) {}

    private final NamedParameterJdbcTemplate jdbc;

    public DashboardQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** get_daily_scores — 평가된 식사가 있는 KST 날짜만, 날짜순. */
    public List<Grouped> dailyScores(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query("select " + KST_DAY + "::date::text as key, " + AVERAGES + EVALUATED
                        + within("m.eaten_at", start) + " group by " + KST_DAY + " order by " + KST_DAY,
                range(userId, start, end), (rs, i) -> new Grouped(rs.getString("key"), averages(rs)));
    }

    /** get_meal_type_averages. */
    public List<MealTypeRow> mealTypeAverages(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query("select m.meal_type::text as key, " + AVERAGES + EVALUATED
                        + within("m.eaten_at", start) + " group by m.meal_type order by m.meal_type",
                range(userId, start, end),
                (rs, i) -> new MealTypeRow(MealType.valueOf(rs.getString("key")), averages(rs)));
    }

    /** get_monthly_averages — 기간 제한(상 · 하한) 없이 모든 달. */
    public List<Grouped> monthlyAverages(UUID userId) {
        String month = "date_trunc('month', timezone('Asia/Seoul', m.eaten_at))";
        return jdbc.query("select to_char(" + month + ", 'YYYY-MM') as key, " + AVERAGES + EVALUATED
                        + " group by " + month + " order by " + month,
                new MapSqlParameterSource("userId", userId),
                (rs, i) -> new Grouped(rs.getString("key"), averages(rs)));
    }

    /** get_period_averages — 늘 한 행. 평가가 없으면 전부 null. */
    public Averages periodAverages(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.queryForObject("select " + AVERAGES + EVALUATED + within("m.eaten_at", start),
                range(userId, start, end), (rs, i) -> averages(rs));
    }

    /** get_weight_series — KST 날짜마다 recorded_at 이 가장 늦은 체중. */
    public List<WeightRow> weightSeries(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        String day = "date_trunc('day', timezone('Asia/Seoul', u.recorded_at))";
        return jdbc.query("select distinct on (" + day + ") " + day + "::date as day, u.weight_kg::text as weight"
                        + " from user_states u where u.user_id = :userId and u.weight_kg is not null"
                        + " and u.recorded_at < :end" + (start == null ? "" : " and u.recorded_at >= :start")
                        + " order by " + day + ", u.recorded_at desc",
                range(userId, start, end),
                (rs, i) -> new WeightRow(rs.getObject("day", LocalDate.class), new BigDecimal(rs.getString("weight"))));
    }

    /** get_medication_records — 기간으로 자르지 않은 전체 기록, effective_from 순. */
    public List<StageRow> medicationStages(UUID userId) {
        return jdbc.query("select stage::text as stage, effective_from from medication_records"
                        + " where user_id = :userId order by effective_from",
                new MapSqlParameterSource("userId", userId),
                (rs, i) -> new StageRow(MedicationStage.valueOf(rs.getString("stage")),
                        rs.getObject("effective_from", LocalDate.class)));
    }

    private static String within(String column, OffsetDateTime start) {
        return " and " + column + " < :end" + (start == null ? "" : " and " + column + " >= :start");
    }

    private static MapSqlParameterSource range(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("start", start)
                .addValue("end", end);
    }

    private static Averages averages(ResultSet rs) throws SQLException {
        return new Averages(decimal(rs, "q"), decimal(rs, "ql"), decimal(rs, "s"));
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        String v = rs.getString(column);
        return v == null ? null : new BigDecimal(v);
    }
}
