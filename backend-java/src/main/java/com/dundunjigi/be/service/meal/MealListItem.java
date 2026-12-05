package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import java.util.UUID;

/**
 * schemas.meal.MealListItem — GET /meals 목록의 항목 하나.
 *
 * @param eatenAt KstDatetime ({@code PythonTime.kstIso})
 * @param skipped "식사 안 함" 끼니. 이때 {@code scores} 는 null 이고 {@code displayName} 은 빈 문자열이다
 */
public record MealListItem(UUID mealId, MealType mealType, String eatenAt, MedicationStage stage, String displayName,
                           String thumbnailUrl, MealScores scores, boolean skipped) {}
