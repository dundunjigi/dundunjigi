package com.dundunjigi.be.service.feedback;

import com.dundunjigi.be.domain.feedback.FeedbackSuggestion;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import java.util.List;

public record MealFeedbackView(Status feedbackStatus, String summary, String reasoning,
                               List<FeedbackSuggestion> suggestions, ExpectedSatiety expectedSatietyPct,
                               SafetyStatus safetyStatus) {
    public enum Status { PENDING, GENERATING, FAILED, READY }

    public record ExpectedSatiety(int current, int after) {}

    static MealFeedbackView empty(Status status, SafetyStatus safetyStatus) {
        return new MealFeedbackView(status, null, null, List.of(), null, safetyStatus);
    }
}
