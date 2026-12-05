package com.dundunjigi.be.domain.feedback;

import java.util.List;

public record FeedbackSuggestion(String foodName, String advice, List<Nutrient> nutrients) {
    public record Nutrient(String code, double amount, String unit) {}
}
