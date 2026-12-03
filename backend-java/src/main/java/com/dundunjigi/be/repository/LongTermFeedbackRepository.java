package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** long_term_feedbacks. 정본 backend/app/crud/insight.py · long_term_feedback.py. */
@Repository
public class LongTermFeedbackRepository {

    public record Row(FeedbackPeriodType periodType, LocalDate periodStart, LocalDate periodEnd, String trendSummary,
                      String recommendation, SafetyStatus safetyStatus, OffsetDateTime updatedAt) {}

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
}
