package com.dundunjigi.be.service.insight;

import com.dundunjigi.be.domain.feedback.FeedbackStatus;
import com.dundunjigi.be.domain.feedback.StaleReason;
import java.time.LocalDate;

/** GET /insights/long-term 응답. 정본 backend/app/schemas/insights.py. */
public record LongTermInsightView(Period period, FeedbackStatus feedbackStatus, boolean dataSufficient,
                                  String trendSummary, String recommendation, String generatedAt, boolean stale,
                                  StaleReason staleReason) {

    /** @param from period=all 이면 null */
    public record Period(LocalDate from, LocalDate to) {}
}
