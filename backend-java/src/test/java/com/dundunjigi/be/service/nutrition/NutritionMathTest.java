package com.dundunjigi.be.service.nutrition;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.repository.FoodRefSearchRepository.Match;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class NutritionMathTest {

    private static BigDecimal d(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    private static Match match(String serving, String kcal, String protein) {
        return new Match("id", "name", d(serving), d(kcal), d(protein), null, null, null, null);
    }

    @Test
    void scalesByAmountOverServing() {
        NutritionInfo n = NutritionMath.scale(match("100", "155.5", "10"), d("120"));
        assertThat(n.kcal()).isEqualTo(186.60);
        assertThat(n.proteinG()).isEqualTo(12.0);
    }

    @Test
    void missingServingOrAmountGivesNull() {
        assertThat(NutritionMath.scale(match("0", "1", "1"), d("100"))).isNull();
        assertThat(NutritionMath.scale(match(null, "1", "1"), d("100"))).isNull();
        assertThat(NutritionMath.scale(match("-5", "1", "1"), d("100"))).isNull();
        assertThat(NutritionMath.scale(match("100", "1", "1"), null)).isNull();
    }

    @Test
    void nullComponentStaysNull() {
        NutritionInfo n = NutritionMath.scale(match("100", null, "10"), d("50"));
        assertThat(n.kcal()).isNull();
        assertThat(n.proteinG()).isEqualTo(5.0);
        assertThat(n.fatG()).isNull();
    }

    @Test
    void repeatingFactorRoundsLikeDecimal() {
        assertThat(NutritionMath.scale(match("30", "1", "1"), d("100")).proteinG()).isEqualTo(3.33);
    }

    @Test
    void quantizeIsHalfEven() {
        // 0.125 -> 0.12, 0.135 -> 0.14 (Python Decimal quantize 기본 반올림)
        assertThat(NutritionMath.scale(match("1", "0.125", "0.135"), d("1")).kcal()).isEqualTo(0.12);
        assertThat(NutritionMath.scale(match("1", "0.125", "0.135"), d("1")).proteinG()).isEqualTo(0.14);
    }
}
