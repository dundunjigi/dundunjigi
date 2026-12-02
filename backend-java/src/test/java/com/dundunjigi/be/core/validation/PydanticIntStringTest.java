package com.dundunjigi.be.core.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 규칙은 NutritionContractTest.limit_edges 로 Python 과 맞췄다. 여기는 값까지 본다(계약 테스트는 1~20 범위만 본다). */
class PydanticIntStringTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "5|5", "' 5 '|5", "+5|5", "05|5", "-0|0", "5.0|5", "5.00|5", "1_0|10", "1_0.0|10", "1_0_0|100",
        "99999999999999999999|99999999999999999999",
        "0__3|3", "0_0_3|3", "00__3|3", "0__0|0", "0__30|30", "-0__3|-3", "0_9_9|99", "0__3.00|3",
    })
    void accepts(String raw, String expected) {
        assertThat(PydanticIntString.parse(raw)).contains(new BigInteger(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "5.", ".5", "5.5", "1e1", "0x5", "true", "1__0", "+_5", "_5", "5_", "5_.0",
        "5.0_0", "+", "-", "+-5", "٥", "５", "\u001c5",
        "0_", "0__", "0_0_", "0__3_", "0_3__0", "0_1__1", "10__0", "0_.0", "0__3."})
    void rejects(String raw) {
        assertThat(PydanticIntString.parse(raw)).isEmpty();
    }
}
