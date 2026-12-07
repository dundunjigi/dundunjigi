package com.dundunjigi.be.domain.feedback;

import java.util.List;

public record MealFeedbackSummary(String summary, List<FeedbackSuggestion> suggestions) {}
