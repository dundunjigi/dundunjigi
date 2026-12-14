package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;

/**
 * 한 끼 채점 입력. 불완전한 값은 호출부가 null 로 넘긴다 (Python {@code evaluate} 의 키워드 인자와 같다).
 *
 * @param satietyAfterPct 사용자가 말한 식후 포만감(%)
 * @param mealKcal 한 끼 열량 합. 음식 하나라도 열량이 비면 null
 * @param baselineMealKcal 평소 한 끼 열량 ({@code users.baseline_meal_kcal})
 * @param weightKg 먹을 때의 체중
 */
public record MealInput(
        Integer satietyAfterPct,
        BigDecimal mealKcal,
        BigDecimal baselineMealKcal,
        BigDecimal proteinG,
        BigDecimal fiberG,
        BigDecimal sodiumMg,
        BigDecimal weightKg) {}
