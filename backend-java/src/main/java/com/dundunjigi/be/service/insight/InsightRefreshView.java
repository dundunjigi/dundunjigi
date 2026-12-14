package com.dundunjigi.be.service.insight;

import com.dundunjigi.be.domain.feedback.FeedbackStatus;

/** POST /insights/long-term/refresh 202 응답. */
public record InsightRefreshView(FeedbackStatus feedbackStatus, int pollIntervalMs) {

    static InsightRefreshView generating() {
        return new InsightRefreshView(FeedbackStatus.GENERATING, 1500);
    }
}
