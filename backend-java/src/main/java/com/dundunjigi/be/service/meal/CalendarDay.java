package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealType;
import java.util.List;

/**
 * schemas.meal.CalendarDay — 달력의 날짜 하나 (KST 기준 하루).
 *
 * @param date {@code YYYY-MM-DD}
 * @param recordedMealTypes enum 선언 순서
 * @param skippedMealTypes {@code recordedMealTypes} 중 "식사 안 함" 끼니. 없으면 빈 목록
 * @param stage 그날 마지막(eaten_at 최신) 끼니의 단계
 */
public record CalendarDay(String date, int count, List<MealType> recordedMealTypes, List<MealType> skippedMealTypes,
                          MedicationStage stage) {}
