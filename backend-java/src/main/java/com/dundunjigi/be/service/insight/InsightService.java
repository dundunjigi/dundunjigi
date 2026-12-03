package com.dundunjigi.be.service.insight;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.FeedbackStatus;
import com.dundunjigi.be.domain.feedback.InsightPeriod;
import com.dundunjigi.be.domain.feedback.LongFeedbackTask;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.feedback.StaleReason;
import com.dundunjigi.be.repository.InsightQueries;
import com.dundunjigi.be.repository.InsightQueries.RefreshTask;
import com.dundunjigi.be.repository.LongTermFeedbackRepository;
import com.dundunjigi.be.repository.LongTermFeedbackRepository.Row;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 장기 피드백 조회 · 새로고침. 정본 backend/app/services/insight.py. 사용자 존재는 확인하지 않는다 (Python 과 같다). */
@Service
public class InsightService {

    private final LongTermFeedbackRepository feedbacks;
    private final InsightQueries queries;
    private final TaskEnqueueRepository queue;
    private final Clock clock;

    public InsightService(LongTermFeedbackRepository feedbacks, InsightQueries queries, TaskEnqueueRepository queue,
                          Clock clock) {
        this.feedbacks = feedbacks;
        this.queries = queries;
        this.queue = queue;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LongTermInsightView longTerm(UUID userId, InsightPeriod period) {
        LocalDate today = today();
        Row row = feedbacks.latest(userId, period.type()).orElse(null);
        RefreshTask task = queries.latestTask(userId, period.type()).orElse(null);
        if (supersededByInsufficientRun(row, task)) {
            row = null;
        }
        FeedbackStatus status = status(row != null, task);
        if (row == null) {
            return new LongTermInsightView(new LongTermInsightView.Period(period.from(today), today), status, false,
                    null, null, null, false, null);
        }
        boolean safe = row.safetyStatus() == SafetyStatus.SAFE;
        StaleReason reason = staleReason(userId, row, today);
        LocalDate from = row.periodType() == FeedbackPeriodType.ALL ? null : row.periodStart();
        return new LongTermInsightView(new LongTermInsightView.Period(from, row.periodEnd()), status, true,
                safe ? row.trendSummary() : null, safe ? row.recommendation() : null,
                PythonTime.kstIso(row.updatedAt()), reason != null, reason);
    }

    /** 대기 · 처리 중인 작업이 있으면 새로 넣지 않는다. 동시 요청은 막지 않는다 (Python 과 같다). */
    @Transactional
    public InsightRefreshView refresh(UUID userId, InsightPeriod period) {
        if (queries.latestTask(userId, period.type()).map(RefreshTask::inFlight).orElse(false)) {
            return InsightRefreshView.generating();
        }
        LocalDate today = today();
        LocalDate from = period.from(today);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId.toString());
        payload.put("periodType", period.type().name());
        payload.put("periodStart", (from == null ? LongFeedbackTask.ALL_PERIOD_START : from).toString());
        payload.put("periodEnd", today.toString());
        queue.enqueue(LongFeedbackTask.TYPE, payload);
        return InsightRefreshView.generating();
    }

    /** 최근 DONE 작업의 창이 행보다 새것이면 그 작업은 데이터 부족으로 행을 못 만든 것이다. */
    static boolean supersededByInsufficientRun(Row row, RefreshTask task) {
        return row != null && task != null && "DONE".equals(task.status())
                && LocalDate.parse(task.periodStart()).isAfter(row.periodStart());
    }

    static FeedbackStatus status(boolean hasRow, RefreshTask task) {
        if (task != null && task.inFlight()) {
            return FeedbackStatus.GENERATING;
        }
        if (hasRow) {
            return FeedbackStatus.READY;
        }
        if (task != null && "FAILED".equals(task.status())) {
            return FeedbackStatus.FAILED;
        }
        if (task != null && "DONE".equals(task.status())) {
            return FeedbackStatus.READY;
        }
        return FeedbackStatus.PENDING;
    }

    /** 검사 끝은 행의 period_end 가 아니라 오늘이다. 순서가 곧 우선순위다. */
    private StaleReason staleReason(UUID userId, Row row, LocalDate today) {
        OffsetDateTime since = row.updatedAt();
        OffsetDateTime start = kstMidnight(row.periodStart());
        OffsetDateTime end = kstMidnight(today.plusDays(1));
        if (queries.deletedSince(userId, since, start, end)) {
            return StaleReason.MEAL_DELETED;
        }
        if (queries.editedSince(userId, since, start, end)) {
            return StaleReason.MEAL_EDITED;
        }
        if (queries.stageChangedSince(userId, since, row.periodStart(), today)) {
            return StaleReason.STAGE_CHANGED;
        }
        return queries.newSince(userId, since, start, end) ? StaleReason.NEW_MEALS : null;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), PythonTime.KST);
    }

    private static OffsetDateTime kstMidnight(LocalDate day) {
        return day.atStartOfDay(PythonTime.KST).toOffsetDateTime();
    }
}
