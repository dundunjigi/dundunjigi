package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.validation.BodyReader;
import java.math.BigDecimal;
import tools.jackson.databind.JsonNode;

/**
 * POST /meals/{mealId}/items 요청. 정본 schemas/meal.py::MealItemCreateRequest ({@code CamelModel} — 모르는 키는 무시).
 * {@code amount} 는 컬럼 자릿수로 반올림한 값, {@code displayName} · {@code unit} 은 공백을 뗀 값이다.
 */
public record MealItemCreateRequest(String displayName, BigDecimal amount, String unit) {

    public static MealItemCreateRequest from(JsonNode node) {
        BodyReader body = BodyReader.lenient(node);
        return new MealItemCreateRequest(
                MealRequestFields.text(body.get("displayName"), "displayName", 255),
                MealRequestFields.amount(body.get("amount"), "amount"),
                MealRequestFields.text(body.get("unit"), "unit", 32));
    }
}
