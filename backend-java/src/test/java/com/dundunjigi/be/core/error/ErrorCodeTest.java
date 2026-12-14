package com.dundunjigi.be.core.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** backend/app/tests/test_error_code_contract.py · backend/app/core/errors.py 를 옮긴 것. */
class ErrorCodeTest {

    /** API 명세서의 도메인 코드. 빠지면 FE 분기가 깨진다. */
    static Stream<String> specCodes() {
        return Stream.of(
                "PROFILE_REQUIRED", "STAGE_NOT_SET", "NOT_CONFIRMED",
                "FOOD_NOT_RECOGNIZED", "ANALYSIS_TIMEOUT",
                "LOW_CONFIDENCE", "NUTRITION_NOT_MATCHED",
                "MEDICAL_QUESTION_DETECTED", "FEEDBACK_GENERATION_FAILED");
    }

    @ParameterizedTest
    @MethodSource("specCodes")
    void spec_code_exists(String name) {
        assertThatCode(() -> ErrorCode.valueOf(name)).doesNotThrowAnyException();
    }

    @Test
    void has_exactly_the_python_codes() {
        assertThat(Arrays.stream(ErrorCode.values()).map(Enum::name))
                .containsExactlyInAnyOrder(
                        "PROFILE_REQUIRED", "STAGE_NOT_SET", "NOT_CONFIRMED",
                        "FOOD_NOT_RECOGNIZED", "ANALYSIS_TIMEOUT",
                        "LOW_CONFIDENCE", "NUTRITION_NOT_MATCHED",
                        "MEDICAL_QUESTION_DETECTED", "FEEDBACK_GENERATION_FAILED",
                        "UNAUTHORIZED", "FORBIDDEN", "USER_NOT_FOUND", "NOT_FOUND",
                        "CONFLICT", "BAD_REQUEST", "VALIDATION_ERROR", "INTERNAL_ERROR");
    }
}
