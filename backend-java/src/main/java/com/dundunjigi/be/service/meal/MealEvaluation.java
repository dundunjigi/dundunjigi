package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.NutrientState;
import com.dundunjigi.be.domain.ScoreAxis;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.scoring.Scores;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** 확정과 평가 재조회가 공유하는 응답. */
public record MealEvaluation(UUID mealId, MealStatus status, MedicationStage stage, Scores scores,
                             List<ScoreAxis> stageEmphasis, List<Nutrient> nutrients, Evidence evidence,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String feedbackStatus) {

    public record Nutrient(String code, String label, BigDecimal current, BigDecimal target, String unit,
                           NutrientState state) {}

    public record Evidence(String dbSource, String stageRuleVersion, String weightProfileVersion,
                           List<String> nutritionSources) {}
}
