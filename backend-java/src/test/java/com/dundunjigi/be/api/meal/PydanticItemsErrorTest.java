package com.dundunjigi.be.api.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기대값은 테스트 이미지(python:3.12-slim + requirements, pydantic 2.14.4)에서
 * {@code MealCreateFoodsRequest.model_validate({"items": json.loads(text)}).errors()[0]} 를 뽑아 그대로 붙였다
 * (task-10 Step 1). loc 은 별칭({@code foodRefId}) 이고, 51개 이상이면 원소를 보기 전에 too_long 하나만 난다.
 */
class PydanticItemsErrorTest {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();

    private static final String OK_ITEM = "{\"foodRefId\":\"a\",\"amount\":1,\"unit\":\"g\"}";

    static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    static String item(String foodRefId, String amount, String unit) {
        return "[{\"foodRefId\":" + foodRefId + ",\"amount\":" + amount + ",\"unit\":" + unit + "}]";
    }

    static String repeat(String element, int n) {
        return "[" + String.join(",", java.util.Collections.nCopies(n, element)) + "]";
    }

    static Stream<Arguments> pythonErrors() {
        return Stream.of(
                Arguments.of("null", "items: Input should be a valid list"),
                Arguments.of("\"x\"", "items: Input should be a valid list"),
                Arguments.of("{}", "items: Input should be a valid list"),
                Arguments.of("[]", "items: List should have at least 1 item after validation, not 0"),
                Arguments.of("[1]", "items.0: Input should be a valid dictionary or object to extract fields from"),
                Arguments.of("[null]", "items.0: Input should be a valid dictionary or object to extract fields from"),
                Arguments.of("[\"abc\"]", "items.0: Input should be a valid dictionary or object to extract fields from"),
                Arguments.of("[[1]]", "items.0: Input should be a valid dictionary or object to extract fields from"),
                Arguments.of("[" + OK_ITEM + ",1]",
                        "items.1: Input should be a valid dictionary or object to extract fields from"),
                Arguments.of("[{}]", "items.0.foodRefId: Field required"),
                Arguments.of("[" + OK_ITEM + ",{}]", "items.1.foodRefId: Field required"),
                Arguments.of(item("1", "1", "\"g\""), "items.0.foodRefId: Input should be a valid string"),
                Arguments.of(item("null", "1", "\"g\""), "items.0.foodRefId: Input should be a valid string"),
                Arguments.of(item("true", "1", "\"g\""), "items.0.foodRefId: Input should be a valid string"),
                Arguments.of(item("\" \"", "1", "\"g\""), "items.0.foodRefId: String should have at least 1 character"),
                Arguments.of(item("\"" + "a".repeat(65) + "\"", "1", "\"g\""),
                        "items.0.foodRefId: String should have at most 64 characters"),
                Arguments.of(item("\"a\"", "\"x\"", "\"g\""), "items.0.amount: Input should be a valid decimal"),
                Arguments.of(item("\"a\"", "\"\"", "\"g\""), "items.0.amount: Input should be a valid decimal"),
                Arguments.of(item("\"a\"", "0", "\"g\""), "items.0.amount: Input should be greater than 0"),
                Arguments.of(item("\"a\"", "-1", "\"g\""), "items.0.amount: Input should be greater than 0"),
                Arguments.of(item("\"a\"", "\"-0\"", "\"g\""), "items.0.amount: Input should be greater than 0"),
                Arguments.of(item("\"a\"", "\"0.001\"", "\"g\""),
                        "items.0.amount: Value error, amount 는 반올림 후에도 0 보다 커야 합니다."),
                Arguments.of(item("\"a\"", "0.004", "\"g\""),
                        "items.0.amount: Value error, amount 는 반올림 후에도 0 보다 커야 합니다."),
                Arguments.of(item("\"a\"", "1000000", "\"g\""),
                        "items.0.amount: Input should be less than or equal to 999999.99"),
                Arguments.of(item("\"a\"", "999999.994", "\"g\""),
                        "items.0.amount: Input should be less than or equal to 999999.99"),
                Arguments.of(item("\"a\"", "\"1e400\"", "\"g\""),
                        "items.0.amount: Input should be less than or equal to 999999.99"),
                Arguments.of(item("\"a\"", "\"NaN\"", "\"g\""), "items.0.amount: Input should be a finite number"),
                Arguments.of(item("\"a\"", "\"sNaN\"", "\"g\""), "items.0.amount: Input should be a finite number"),
                Arguments.of(item("\"a\"", "\"Infinity\"", "\"g\""), "items.0.amount: Input should be a finite number"),
                Arguments.of(item("\"a\"", "1e400", "\"g\""), "items.0.amount: Input should be a finite number"),
                Arguments.of(item("\"a\"", "NaN", "\"g\""), "items.0.amount: Input should be a finite number"),
                Arguments.of(item("\"a\"", "true", "\"g\""),
                        "items.0.amount: Decimal input should be an integer, float, string or Decimal object"),
                Arguments.of(item("\"a\"", "[1]", "\"g\""),
                        "items.0.amount: Decimal input should be an integer, float, string or Decimal object"),
                Arguments.of(item("\"a\"", "{}", "\"g\""),
                        "items.0.amount: Decimal input should be an integer, float, string or Decimal object"),
                Arguments.of(item("\"a\"", "null", "\"g\""),
                        "items.0.amount: Decimal input should be an integer, float, string or Decimal object"),
                Arguments.of(item("\"a\"", "1", "\"kg\""), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of(item("\"a\"", "1", "1"), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of(item("\"a\"", "1", "\"G\""), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of(item("\"a\"", "1", "\" g\""), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of(item("\"a\"", "1", "null"), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of(item("\"a\"", "1", "true"), "items.0.unit: Input should be 'g' or 'ml'"),
                Arguments.of("[{\"foodRefId\":\"a\",\"amount\":1}]", "items.0.unit: Field required"),
                Arguments.of("[{\"amount\":1,\"unit\":\"g\"}]", "items.0.foodRefId: Field required"),
                Arguments.of("[{\"foodRefId\":\"a\",\"unit\":\"kg\"}]", "items.0.amount: Field required"),
                Arguments.of(repeat(OK_ITEM, 51), "items: List should have at most 50 items after validation, not 51"),
                Arguments.of(repeat("1", 51), "items: List should have at most 50 items after validation, not 51"),
                Arguments.of(repeat("{}", 51), "items: List should have at most 50 items after validation, not 51"),
                Arguments.of(repeat("1", 60), "items: List should have at most 50 items after validation, not 60"));
    }

    @ParameterizedTest
    @MethodSource("pythonErrors")
    void first_error_matches_python(String text, String expected) {
        assertThat(PydanticItemsError.firstError(json(text))).contains(expected);
        assertThatThrownBy(() -> PydanticItemsError.validate(json(text)))
                .isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(e.httpStatus()).isEqualTo(422);
                    assertThat(e.getMessage()).isEqualTo(expected);
                });
    }

    @Test
    void valid_items_are_stripped_and_scaled() {
        List<SelectedFoodRequest> foods = PydanticItemsError.validate(json(
                "[{\"foodRefId\":\" a \",\"amount\":1,\"unit\":\"g\"},"
                        + "{\"food_ref_id\":\"b\",\"amount\":\"1.505\",\"unit\":\"ml\",\"extra\":1},"
                        + "{\"foodRefId\":\"c\",\"amount\":1.5,\"unit\":\"g\"}]"));
        assertThat(foods).containsExactly(
                new SelectedFoodRequest("a", new BigDecimal("1.00"), "g"),
                new SelectedFoodRequest("b", new BigDecimal("1.51"), "ml"),
                new SelectedFoodRequest("c", new BigDecimal("1.50"), "g"));
        assertThat(PydanticItemsError.firstError(json(repeat(OK_ITEM, 50)))).isEmpty();
    }

    /** 별칭과 이름이 함께 오면 별칭을 쓴다 (CamelModel 은 extra 를 막지 않는다 — 이미지 pydantic 2.14.4 에서 확인). */
    @Test
    void alias_wins_over_field_name() {
        assertThat(PydanticItemsError.validate(json(
                "[{\"foodRefId\":\"a\",\"food_ref_id\":\"b\",\"amount\":1,\"unit\":\"g\"}]")))
                .extracting(SelectedFoodRequest::foodRefId).containsExactly("a");
    }
}
