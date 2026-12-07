package com.dundunjigi.be.domain.meal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Python {@code services.meal.to_grams}. 기대값은 Python 으로 확인했다. */
class GramsTest {

    @ParameterizedTest
    @CsvSource({"250,g,250.00", "250,G,250.00", "250,그램,250.00", "200,ml,200.00", "200,mL,200.00",
            "200,ML,200.00", "200,밀리리터,200.00", "1.005,g,1.00", "1.015,g,1.02", "250,' g ',250.00", "0,g,0.00",
            "250,' g ',250.00"})
    void convertsGramEquivalentUnits(String amount, String unit, String expected) {
        assertThat(Grams.toGrams(new BigDecimal(amount), unit)).isEqualByComparingTo(expected).hasScaleOf(2);
    }

    @Test
    void otherUnitsAndNegativesAreNull() {
        assertThat(Grams.toGrams(new BigDecimal("2"), "개")).isNull();
        assertThat(Grams.toGrams(new BigDecimal("2"), "kg")).isNull();
        assertThat(Grams.toGrams(new BigDecimal("-1"), "g")).isNull();
        assertThat(Grams.toGrams(null, "g")).isNull();
        assertThat(Grams.toGrams(BigDecimal.ONE, null)).isNull();
    }
}
