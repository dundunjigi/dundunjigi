package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.MealType;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 홈 읽기. 정본 backend/app/crud/meal.py(list_meals_in_range · get_latest_meal_with_satiety_after) · satiety · feedback. */
@Repository
public class HomeQueries {

    public record MealRow(UUID id, MealType mealType, OffsetDateTime eatenAt, String imageKey, boolean skipped,
                          BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {}

    public record SatietySource(UUID mealId, OffsetDateTime eatenAt, int satietyAfter) {}

    private final NamedParameterJdbcTemplate jdbc;

    public HomeQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code [start, end)} 의 지워지지 않은 식사, (eaten_at, id) 오름차순. */
    public List<MealRow> mealsInRange(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query("""
                select m.id, m.meal_type::text as meal_type, m.eaten_at, m.image_key, m.skipped,
                       e.quantity_score::text as quantity, e.quality_score::text as quality,
                       e.satiety_score::text as satiety
                from meals m left join qqs_evaluations e on e.meal_id = m.id
                where m.user_id = :userId and m.deleted_at is null and m.eaten_at >= :start and m.eaten_at < :end
                order by m.eaten_at, m.id
                """,
                new MapSqlParameterSource().addValue("userId", userId).addValue("start", start).addValue("end", end),
                (rs, i) -> new MealRow(rs.getObject("id", UUID.class), MealType.valueOf(rs.getString("meal_type")),
                        rs.getObject("eaten_at", OffsetDateTime.class), rs.getString("image_key"),
                        rs.getBoolean("skipped"), decimal(rs, "quantity"), decimal(rs, "quality"),
                        decimal(rs, "satiety")));
    }

    /** 날짜 제한 없이 satiety_after 가 기록된 가장 최근 식사. */
    public Optional<SatietySource> latestMealWithSatietyAfter(UUID userId) {
        return jdbc.query("""
                select m.id, m.eaten_at, s.satiety_after
                from meals m join satiety_logs s on s.meal_id = m.id
                where m.user_id = :userId and m.deleted_at is null and s.satiety_after is not null
                order by m.eaten_at desc, m.id desc limit 1
                """, new MapSqlParameterSource("userId", userId),
                (rs, i) -> new SatietySource(rs.getObject("id", UUID.class),
                        rs.getObject("eaten_at", OffsetDateTime.class), rs.getInt("satiety_after")))
                .stream().findFirst();
    }

    /** 식후 시점이 가장 늦은 사후 체크인의 값. */
    public Optional<Integer> latestCheckinPct(UUID mealId) {
        return jdbc.query("select satiety_pct from satiety_checkins where meal_id = :mealId"
                        + " order by checkin_offset_hours desc limit 1",
                new MapSqlParameterSource("mealId", mealId), (rs, i) -> rs.getInt("satiety_pct"))
                .stream().findFirst();
    }

    /** 그 끼니 피드백 본문 — SAFE 가 아니면(가드레일 전 · 차단) 비어 있다. 본문이 null 이어도 비어 있다. */
    public Optional<String> safeFeedbackBody(UUID mealId) {
        List<String> bodies = jdbc.query(
                "select body from meal_feedbacks where meal_id = :mealId and safety_status = 'SAFE'",
                new MapSqlParameterSource("mealId", mealId), (rs, i) -> rs.getString("body"));
        return bodies.isEmpty() ? Optional.empty() : Optional.ofNullable(bodies.get(0));
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        String v = rs.getString(column);
        return v == null ? null : new BigDecimal(v);
    }
}
