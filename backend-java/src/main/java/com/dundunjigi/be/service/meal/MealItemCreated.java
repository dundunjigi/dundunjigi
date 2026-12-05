package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.MealStatus;
import java.util.UUID;

/** add_item 의 결과 — {@code MealItemCreateResponse}. matched 는 "영양정보가 나가는가" 다. */
public record MealItemCreated(UUID itemId, boolean matched, NutritionInfo nutrition, MealStatus status,
                              boolean isRecalculation) {}
