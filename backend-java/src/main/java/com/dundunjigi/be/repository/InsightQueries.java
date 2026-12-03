package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.LongFeedbackTask;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 장기 피드백의 상태 판정용 읽기 — 최근 작업, 생성 뒤에 바뀐 것. 정본 backend/app/crud/{insight,meal,medication}.py. */
@Repository
public class InsightQueries {

    /** @param periodStart payload 의 값 그대로 */
    public record RefreshTask(String status, String periodStart) {
        /** TaskStatus.is_in_flight. */
        public boolean inFlight() {
            return "PENDING".equals(status) || "PROCESSING".equals(status);
        }
    }

    private static final String MEAL_IN_RANGE =
            "select exists (select 1 from meals m where m.user_id = ? and m.eaten_at >= ? and m.eaten_at < ?";

    private final JdbcTemplate jdbc;

    public InsightQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<RefreshTask> latestTask(UUID userId, FeedbackPeriodType type) {
        return jdbc.query("select status::text as status, payload ->> 'periodStart' as period_start from task_queue"
                        + " where type = ? and payload ->> 'userId' = ? and payload ->> 'periodType' = ?"
                        + " order by created_at desc limit 1",
                (rs, i) -> new RefreshTask(rs.getString("status"), rs.getString("period_start")),
                LongFeedbackTask.TYPE, userId.toString(), type.name()).stream().findFirst();
    }

    /** since 전에 있던 식사가 since 뒤에 지워졌다. */
    public boolean deletedSince(UUID userId, OffsetDateTime since, OffsetDateTime start, OffsetDateTime end) {
        return exists(MEAL_IN_RANGE + " and m.deleted_at > ? and m.created_at <= ?)", userId, start, end, since, since);
    }

    /** since 전에 있던 식사가 다시 평가됐거나, 평가가 지워진 채 재계산을 기다린다. */
    public boolean editedSince(UUID userId, OffsetDateTime since, OffsetDateTime start, OffsetDateTime end) {
        return exists("select exists (select 1 from meals m left join qqs_evaluations e on e.meal_id = m.id"
                        + " where m.user_id = ? and m.deleted_at is null and m.eaten_at >= ? and m.eaten_at < ?"
                        + " and m.created_at <= ? and (e.computed_at > ? or (e.id is null and m.is_recalculation)))",
                userId, start, end, since, since);
    }

    public boolean stageChangedSince(UUID userId, OffsetDateTime since, LocalDate from, LocalDate to) {
        return exists("select exists (select 1 from medication_records where user_id = ?"
                + " and effective_from between ? and ? and created_at > ?)", userId, from, to, since);
    }

    public boolean newSince(UUID userId, OffsetDateTime since, OffsetDateTime start, OffsetDateTime end) {
        return exists(MEAL_IN_RANGE + " and m.deleted_at is null and m.created_at > ?)", userId, start, end, since);
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }
}
