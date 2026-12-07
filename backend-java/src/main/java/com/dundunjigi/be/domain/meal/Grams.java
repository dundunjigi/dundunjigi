package com.dundunjigi.be.domain.meal;

import com.dundunjigi.be.core.text.PythonStrings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

/**
 * 양 + 단위 → g. Python {@code services.meal.to_grams}.
 *
 * <p>환산표가 없다 — "2개" 를 g 으로 바꿀 근거가 DB 에 없으므로 지어내지 않고 null 이다. g · ml 계열만 그대로 옮긴다.
 */
public final class Grams {

    private static final Set<String> GRAM_EQUIVALENT_UNITS = Set.of("g", "G", "그램", "ml", "mL", "ML", "밀리리터");

    private Grams() {}

    /** 옮길 수 없으면 null. 컬럼이 Numeric(8, 2) 라 소수 둘째 자리로 맞춘다 (Python quantize 기본 = HALF_EVEN). */
    public static BigDecimal toGrams(BigDecimal amount, String unit) {
        if (amount == null || unit == null) {
            return null;
        }
        if (!GRAM_EQUIVALENT_UNITS.contains(PythonStrings.strip(unit))) {
            return null;
        }
        if (amount.signum() < 0) {
            return null;
        }
        return amount.setScale(2, RoundingMode.HALF_EVEN);
    }
}
