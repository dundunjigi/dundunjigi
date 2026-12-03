package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.domain.meal.MealType;
import java.util.List;

/**
 * multipart(사진) · JSON(고른 음식 · 식사 안 함) 을 같은 모양으로 정리한 결과. 정본 endpoints/meals.py::_ParsedMealInput.
 * {@code skipped} 면 {@code imageBytes} · {@code items} 가 둘 다 null, 아니면 정확히 하나만 차 있다. {@code eatenAt} 은
 * 시간대가 있다.
 */
public record ParsedMealInput(MealType mealType, PyDateTime eatenAt, byte[] imageBytes, String imageFilename,
                              Integer satietyBeforePct, List<SelectedFoodRequest> items, boolean skipped) {}
