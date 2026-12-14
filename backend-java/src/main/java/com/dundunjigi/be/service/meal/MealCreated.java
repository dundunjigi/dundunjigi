package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.meal.AnalysisStep;
import com.dundunjigi.be.domain.meal.MealStatus;
import java.util.List;
import java.util.UUID;

/**
 * POST /meals 응답. Python {@code schemas.meal.MealCreateResponse}. 분석을 거치지 않는 끼니(고른 음식 · 식사 안 함)는
 * {@code pollIntervalMs} · {@code timeoutMs} 가 null 이다 — 키는 남는다.
 */
public record MealCreated(UUID mealId, MealStatus status, List<AnalysisStep> steps, Integer pollIntervalMs,
                          Integer timeoutMs) {}
