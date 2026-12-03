package com.dundunjigi.be.domain.meal;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** schemas.meal.MealScores — Q/Q/S 점수. 평균 · 저장값을 Python {@code round(Decimal)}(반올림 짝수)로 정수로 만든다. */
public record MealScores(Integer quantity, Integer quality, Integer satiety) {

    /** services.meal._build_scores — 셋 다 없으면(미평가) null. */
    public static MealScores ofEvaluation(BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {
        if (quantity == null && quality == null && satiety == null) {
            return null;
        }
        return of(quantity, quality, satiety);
    }

    /** 늘 객체 — 달력 요약 · 대시보드의 평균. */
    public static MealScores of(BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {
        return new MealScores(round(quantity), round(quality), round(satiety));
    }

    private static Integer round(BigDecimal v) {
        return v == null ? null : v.setScale(0, RoundingMode.HALF_EVEN).intValueExact();
    }
}
