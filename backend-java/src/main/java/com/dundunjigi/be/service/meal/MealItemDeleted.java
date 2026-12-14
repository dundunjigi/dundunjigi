package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.meal.MealStatus;

/** delete_item 의 결과 — {@code MealItemDeleteResponse}. steps 는 없다. */
public record MealItemDeleted(MealStatus status, boolean isRecalculation) {}
