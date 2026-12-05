package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.meal.AnalysisStep;
import com.dundunjigi.be.domain.meal.MealStatus;
import java.util.List;

/** update_items 의 결과 — {@code MealItemsUpdateResponse}. */
public record MealItemsUpdated(MealStatus status, boolean isRecalculation, List<AnalysisStep> steps) {}
