package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.MealStatus;
import java.util.UUID;

/** set_item_nutrition 의 결과 — {@code NutritionUpdateResponse}. nutritionSource 는 USER_INPUT · PUBLIC_DB · null. */
public record NutritionUpdated(UUID itemId, boolean matched, String nutritionSource, NutritionInfo nutrition,
                               MealStatus status, boolean isRecalculation) {}
