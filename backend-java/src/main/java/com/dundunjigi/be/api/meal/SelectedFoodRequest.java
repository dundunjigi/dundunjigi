package com.dundunjigi.be.api.meal;

import java.math.BigDecimal;

/**
 * POST /meals (고른 음식) 의 항목 하나 — schemas/meal.py::MealCreateFoodItem. {@code foodRefId} 는 공백을 뗀 값,
 * {@code amount} 는 컬럼 자릿수로 반올림한 값, {@code unit} 은 g · ml.
 */
public record SelectedFoodRequest(String foodRefId, BigDecimal amount, String unit) {}
