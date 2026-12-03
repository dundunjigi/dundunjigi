package com.dundunjigi.be.service.meal;

/** schemas.meal.CalendarSummary — 그 달 전체 요약. {@code avgScores} 는 늘 객체다 (각 값만 null 일 수 있다). */
public record CalendarSummary(int totalMeals, MealScores avgScores) {}
