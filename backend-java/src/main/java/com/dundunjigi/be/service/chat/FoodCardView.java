package com.dundunjigi.be.service.chat;

import com.dundunjigi.be.domain.feedback.FeedbackSuggestion.Nutrient;
import java.util.List;
import java.util.UUID;

/** {@code effects} 는 {@code food_refs} 의 100g 당 성분 — 끼니 피드백 화면과 같은 숫자다. */
public record FoodCardView(UUID foodCardId, String foodName, List<Nutrient> effects) {}
