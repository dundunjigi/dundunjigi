package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticDecimal;
import java.math.BigDecimal;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * PUT /meals/{mealId}/items/{itemId}/nutrition 요청. 정본 schemas/nutrition.py::NutritionUpdateRequest — 후보 선택
 * ({@code foodRefId}) 과 직접 입력({@code manual}) 중 <b>정확히 하나</b>, 직접 입력은 값이 하나 이상. 명시 null 은 생략과 같다.
 */
public record NutritionUpdateRequest(String foodRefId, ManualNutrition manual) {

    /** {@code _MAX_NUTRIENT}. */
    static final BigDecimal MAX_NUTRIENT = new BigDecimal("1000000");
    /** {@code meal_items.manual_*} = Numeric(10, 3). */
    static final int MAX_DIGITS = 10;
    static final int DECIMAL_PLACES = 3;

    public static NutritionUpdateRequest from(JsonNode node) {
        BodyReader body = BodyReader.lenient(node);
        JsonNode ref = body.present("foodRefId");
        JsonNode manualNode = body.present("manual");
        NutritionUpdateRequest r = new NutritionUpdateRequest(
                ref == null ? null : MealRequestFields.text(ref, "foodRefId", 64),
                manualNode == null ? null : manual(manualNode));
        if ((r.foodRefId == null) == (r.manual == null)) {
            throw new RequestValidationError("body", "value_error"); // "foodRefId 와 manual 중 하나만 보내야 합니다."
        }
        if (r.manual != null && Stream.of(r.manual.kcal(), r.manual.proteinG(), r.manual.fatG(), r.manual.carbG(),
                r.manual.fiberG(), r.manual.sodiumMg()).allMatch(v -> v == null)) {
            throw new RequestValidationError("body", "value_error"); // "직접 입력에 값이 하나도 없습니다."
        }
        return r;
    }

    private static ManualNutrition manual(JsonNode node) {
        BodyReader m = BodyReader.lenient(node);
        return new ManualNutrition(nutrient(m, "kcal"), nutrient(m, "proteinG"), nutrient(m, "fatG"),
                nutrient(m, "carbG"), nutrient(m, "fiberG"), nutrient(m, "sodiumMg"));
    }

    /** {@code ManualNutrient = Annotated[Decimal, Field(ge=0, le=1000000, max_digits=10, decimal_places=3)]} | None. */
    private static BigDecimal nutrient(BodyReader m, String field) {
        JsonNode node = m.present(field);
        if (node == null) {
            return null;
        }
        BigDecimal v = PydanticDecimal.parse(node, field);
        if (v.signum() < 0 || v.compareTo(MAX_NUTRIENT) > 0) {
            throw new RequestValidationError(field, "range");
        }
        // pydantic 은 정규화한 값으로 센다: 소수 자릿수 = 지수가 음수면 -지수, 전체 자릿수 = max(유효 숫자, 소수 자릿수)
        BigDecimal normalized = v.stripTrailingZeros();
        int places = Math.max(normalized.scale(), 0);
        int digits = normalized.scale() >= 0
                ? Math.max(normalized.precision(), places)
                : normalized.precision() - normalized.scale();
        if (places > DECIMAL_PLACES) {
            throw new RequestValidationError(field, "decimal_max_places");
        }
        if (digits > MAX_DIGITS) {
            throw new RequestValidationError(field, "decimal_max_digits");
        }
        return v;
    }
}
