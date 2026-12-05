package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealType;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 식사 목록 · 달력 읽기. 정본 backend/app/crud/meal.py 의 {@code list_meals} · {@code get_display_names} ·
 * {@code get_calendar_days} · {@code get_day_stages} · {@code get_calendar_summary}.
 *
 * <p>SQL 을 직접 적는 이유:
 * <ul>
 *   <li>KST 날짜는 {@code kst_day} 와 같은 식 {@code date_trunc('day', timezone('Asia/Seoul', eaten_at))} 이어야 한다.
 *   <li>{@code array_agg(distinct enum)} 은 enum 선언 순서로 정렬된다. {@code ::text[]} 를 집계 <b>바깥</b>에 둬야 그 순서가
 *       남는다 (안쪽에서 text 로 바꾸면 글자 순이 된다).
 *   <li>점수는 NUMERIC 그대로 text 로 읽어 {@link BigDecimal} 로 만든다 — 평균의 자릿수를 드라이버가 건드리지 않게.
 * </ul>
 * 시각 파라미터는 {@link OffsetDateTime}(timestamptz)로만 넘긴다.
 */
@Repository
public class MealListQueries {

    /** crud.meal.kst_day. */
    static final String KST_DAY = "date_trunc('day', timezone('Asia/Seoul', m.eaten_at))";

    public record ListRow(UUID id, MealType mealType, OffsetDateTime eatenAt, String imageKey, boolean skipped,
                          MedicationStage stage, BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {}

    /** @param skippedMealTypes FILTER 에 걸린 행이 없으면 null (Python 과 같다) */
    public record DayRow(String day, int count, List<MealType> mealTypes, List<MealType> skippedMealTypes) {}

    public record SummaryRow(int totalMeals, BigDecimal avgQuantity, BigDecimal avgQuality, BigDecimal avgSatiety) {}

    private final NamedParameterJdbcTemplate jdbc;

    public MealListQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * list_meals — {@code user_id} 의 지워지지 않은 식사를 (eaten_at, id) 내림차순으로 최대 {@code limit} 개.
     * {@code before} 가 있으면 (before, beforeId) 보다 "이전" 것만 — 커서 페이지네이션.
     */
    public List<ListRow> list(UUID userId, int limit, OffsetDateTime before, UUID beforeId) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("limit", limit);
        StringBuilder sql = new StringBuilder("""
                select m.id, m.meal_type::text as meal_type, m.eaten_at, m.image_key, m.skipped, s.stage::text as stage,
                       e.quantity_score::text as quantity, e.quality_score::text as quality,
                       e.satiety_score::text as satiety
                from meals m
                join medication_snapshots s on s.id = m.medication_snapshot_id
                left join qqs_evaluations e on e.meal_id = m.id
                where m.user_id = :userId and m.deleted_at is null
                """);
        if (before != null) {
            sql.append(" and (m.eaten_at < :before or (m.eaten_at = :before and m.id < :beforeId))\n");
            p.addValue("before", before).addValue("beforeId", beforeId);
        }
        sql.append(" order by m.eaten_at desc, m.id desc limit :limit");
        return jdbc.query(sql.toString(), p, (rs, i) -> new ListRow(
                rs.getObject("id", UUID.class),
                MealType.valueOf(rs.getString("meal_type")),
                rs.getObject("eaten_at", OffsetDateTime.class),
                rs.getString("image_key"),
                rs.getBoolean("skipped"),
                MedicationStage.valueOf(rs.getString("stage")),
                decimal(rs, "quantity"),
                decimal(rs, "quality"),
                decimal(rs, "satiety")));
    }

    /** get_display_names — meal 별 display_name 을 meal_items.id 순서로 {@code ", "} 로 잇는다. 항목 없는 meal 은 빠진다. */
    public Map<UUID, String> displayNames(Collection<UUID> mealIds) {
        Map<UUID, List<String>> names = new LinkedHashMap<>();
        if (mealIds.isEmpty()) {
            return Map.of();
        }
        jdbc.query("select meal_id, display_name from meal_items where meal_id in (:ids) order by meal_id, id",
                new MapSqlParameterSource("ids", mealIds),
                rs -> {
                    names.computeIfAbsent(rs.getObject("meal_id", UUID.class), k -> new ArrayList<>())
                            .add(rs.getString("display_name"));
                });
        Map<UUID, String> joined = new LinkedHashMap<>();
        names.forEach((id, list) -> joined.put(id, String.join(", ", list)));
        return joined;
    }

    /** get_calendar_days — KST 날짜별 (day, count, meal_types, skipped_meal_types). 식사 안 함 끼니도 센다. */
    public List<DayRow> calendarDays(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.query("select " + KST_DAY + "::date::text as day, count(*) as count,"
                        + " array_agg(distinct m.meal_type)::text[] as meal_types,"
                        + " (array_agg(distinct m.meal_type) filter (where m.skipped is true))::text[] as skipped_meal_types"
                        + " from meals m"
                        + " where m.user_id = :userId and m.deleted_at is null"
                        + " and m.eaten_at >= :start and m.eaten_at < :end"
                        + " group by " + KST_DAY + " order by " + KST_DAY,
                range(userId, start, end),
                (rs, i) -> new DayRow(rs.getString("day"), rs.getInt("count"),
                        mealTypes(rs.getArray("meal_types")), mealTypes(rs.getArray("skipped_meal_types"))));
    }

    /** get_day_stages — 날짜별 대표 stage: 그날 마지막(eaten_at 최신)에 먹은 식사의 단계. {@code start} 가 null 이면 하한 없음. */
    public Map<String, MedicationStage> dayStages(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        Map<String, MedicationStage> stages = new LinkedHashMap<>();
        jdbc.query("select distinct on (" + KST_DAY + ") " + KST_DAY + "::date::text as day, s.stage::text as stage"
                        + " from meals m join medication_snapshots s on s.id = m.medication_snapshot_id"
                        + " where m.user_id = :userId and m.deleted_at is null and m.eaten_at < :end"
                        + (start == null ? "" : " and m.eaten_at >= :start")
                        + " order by " + KST_DAY + ", m.eaten_at desc",
                range(userId, start, end),
                rs -> {
                    stages.put(rs.getString("day"), MedicationStage.valueOf(rs.getString("stage")));
                });
        return stages;
    }

    /** get_calendar_summary — 총 식사 수와 평균 Q/Q/S. 미평가 식사는 평균에서 빠진다 (avg 가 NULL 을 건너뛴다). */
    public SummaryRow summary(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return jdbc.queryForObject("select count(m.id) as total, avg(e.quantity_score)::text as q,"
                        + " avg(e.quality_score)::text as ql, avg(e.satiety_score)::text as s"
                        + " from meals m left join qqs_evaluations e on e.meal_id = m.id"
                        + " where m.user_id = :userId and m.deleted_at is null"
                        + " and m.eaten_at >= :start and m.eaten_at < :end",
                range(userId, start, end),
                (rs, i) -> new SummaryRow(rs.getInt("total"), decimal(rs, "q"), decimal(rs, "ql"), decimal(rs, "s")));
    }

    private static MapSqlParameterSource range(UUID userId, OffsetDateTime start, OffsetDateTime end) {
        return new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("start", start)
                .addValue("end", end);
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        String v = rs.getString(column);
        return v == null ? null : new BigDecimal(v);
    }

    private static List<MealType> mealTypes(Array array) throws SQLException {
        if (array == null) {
            return null;
        }
        List<MealType> out = new ArrayList<>();
        for (Object v : (Object[]) array.getArray()) {
            out.add(MealType.valueOf((String) v));
        }
        return out;
    }
}
