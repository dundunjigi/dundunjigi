package com.dundunjigi.be.service.nutrition;

import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.repository.FoodRefSearchRepository.Match;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * 기준량 값을 먹은 양만큼 환산한다. 정본 backend/app/services/nutrition.py 의 {@code _nutrition_from_food_ref} · {@code _scale}.
 * 숫자가 Python Decimal 과 같아야 하므로 기본 컨텍스트(28자리 HALF_EVEN)로 나누고 곱한 뒤 0.01 로 quantize(HALF_EVEN)한다.
 */
final class NutritionMath {

    /** Python decimal 기본 컨텍스트. */
    private static final MathContext CONTEXT = new MathContext(28, RoundingMode.HALF_EVEN);

    private NutritionMath() {}

    /** 먹은 양을 모르거나 기준량이 없거나 0 이하면 환산 근거가 없다 — null. 성분이 없는 칸만 null. */
    static NutritionInfo scale(Match m, BigDecimal amountG) {
        BigDecimal serving = m.servingSize();
        if (amountG == null || serving == null || serving.signum() <= 0) {
            return null;
        }
        BigDecimal factor = amountG.divide(serving, CONTEXT);
        return new NutritionInfo(scaled(m.calories(), factor), scaled(m.proteinG(), factor), scaled(m.fatG(), factor),
                scaled(m.carbohydrateG(), factor), scaled(m.fiberG(), factor), scaled(m.sodiumMg(), factor));
    }

    private static Double scaled(BigDecimal value, BigDecimal factor) {
        if (value == null) {
            return null;
        }
        return value.multiply(factor, CONTEXT).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }
}
