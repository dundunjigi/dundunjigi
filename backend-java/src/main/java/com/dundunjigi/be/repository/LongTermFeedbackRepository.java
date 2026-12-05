package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** long_term_feedbacks. 정본 backend/app/crud/insight.py · long_term_feedback.py. */
@Repository
public class LongTermFeedbackRepository {

    public record Row(FeedbackPeriodType periodType, LocalDate periodStart, LocalDate periodEnd, String trendSummary,
                      String recommendation, SafetyStatus safetyStatus, OffsetDateTime updatedAt) {}

    public record Source(UUID dailyFeedbackId, String summary) {}

    private final JdbcTemplate jdbc;

    public LongTermFeedbackRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** get_latest — 창이 오늘과 달라도 가장 늦은 행. */
    public Optional<Row> latest(UUID userId, FeedbackPeriodType type) {
        return jdbc.query("select period_type::text as period_type, period_start, period_end, trend_summary,"
                        + " recommendation, safety_status::text as safety_status, updated_at from long_term_feedbacks"
                        + " where user_id = ? and period_type = ?::feedback_period_type"
                        + " order by period_start desc, created_at desc limit 1",
                (rs, i) -> new Row(FeedbackPeriodType.valueOf(rs.getString("period_type")),
                        rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                        rs.getString("trend_summary"), rs.getString("recommendation"),
                        SafetyStatus.valueOf(rs.getString("safety_status")),
                        rs.getObject("updated_at", OffsetDateTime.class)),
                userId, type.name()).stream().findFirst();
    }

    /** get_latest_safe — 챗봇 컨텍스트용. 가장 최근에 갱신된, 보여 줘도 되는 행. */
    public Optional<Row> latestSafe(UUID userId) {
        return jdbc.query("select period_type::text as period_type, period_start, period_end, trend_summary,"
                        + " recommendation, safety_status::text as safety_status, updated_at from long_term_feedbacks"
                        + " where user_id = ? and safety_status = 'SAFE' and length(btrim(trend_summary)) > 0"
                        + " order by updated_at desc limit 1",
                (rs, i) -> new Row(FeedbackPeriodType.valueOf(rs.getString("period_type")),
                        rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                        rs.getString("trend_summary"), rs.getString("recommendation"),
                        SafetyStatus.valueOf(rs.getString("safety_status")),
                        rs.getObject("updated_at", OffsetDateTime.class)),
                userId).stream().findFirst();
    }

    /** list_period_sources — SAFE 이고 summary 가 있는 하루 피드백, 날짜순. {@code from} 이 null 이면 하한 없음. */
    public List<Source> periodSources(UUID userId, LocalDate from, LocalDate to) {
        List<Object> args = new ArrayList<>(List.of(userId, to));
        if (from != null) {
            args.add(from);
        }
        return jdbc.query("select id, summary from daily_feedbacks where user_id = ? and feedback_date <= ?"
                        + " and safety_status = 'SAFE' and summary is not null"
                        + (from == null ? "" : " and feedback_date >= ?") + " order by feedback_date",
                (rs, i) -> new Source(rs.getObject("id", UUID.class), rs.getString("summary")), args.toArray());
    }

    /** Postgres 의 float8 글자 — Python 이 float 를 VARCHAR 칸에 넣을 때와 같은 표기({@code 100.0} → {@code 100}). */
    public String float8Text(double value) {
        return jdbc.queryForObject("select ?::float8::text", String.class, value);
    }

    /** upsert — 다시 만들면 id · created_at 은 그대로고 updated_at 을 새로 찍는다 (generatedAt · stale 기준). */
    public UUID upsert(UUID userId, FeedbackPeriodType type, LocalDate start, LocalDate end, String trendSummary,
                       String recommendation, String chartDataJson, String modelVersion, SafetyStatus safety) {
        return jdbc.queryForObject("insert into long_term_feedbacks (id, user_id, period_type, period_start,"
                        + " period_end, trend_summary, recommendation, chart_data, model_version, safety_status)"
                        + " values (?, ?, ?::feedback_period_type, ?, ?, ?, ?, ?::jsonb, ?, ?::safety_status)"
                        + " on conflict (user_id, period_type, period_start) do update set period_end = excluded.period_end,"
                        + " trend_summary = excluded.trend_summary, recommendation = excluded.recommendation,"
                        + " chart_data = excluded.chart_data, model_version = excluded.model_version,"
                        + " safety_status = excluded.safety_status, updated_at = now() returning id",
                UUID.class, UUID.randomUUID(), userId, type.name(), start, end, trendSummary, recommendation,
                chartDataJson, modelVersion, safety.name());
    }

    public void replaceSources(UUID longTermFeedbackId, List<UUID> dailyFeedbackIds) {
        jdbc.update("delete from long_term_feedback_sources where long_term_feedback_id = ?", longTermFeedbackId);
        jdbc.batchUpdate("insert into long_term_feedback_sources (long_term_feedback_id, daily_feedback_id)"
                        + " values (?, ?)",
                dailyFeedbackIds.stream().map(id -> new Object[] {longTermFeedbackId, id}).toList());
    }

    /** delete_for_period — 근거 링크는 FK CASCADE. */
    public void delete(UUID userId, FeedbackPeriodType type, LocalDate start) {
        jdbc.update("delete from long_term_feedbacks where user_id = ? and period_type = ?::feedback_period_type"
                + " and period_start = ?", userId, type.name(), start);
    }
}
