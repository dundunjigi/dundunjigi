package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * PATCH /meals/{mealId}/items 요청. 정본 schemas/meal.py::MealItemsUpdateRequest — 항목 1~50개, 같은 itemId 두 번은 422.
 * 항목마다 세 필드가 모두 필수다 (통째로 교체).
 */
public record MealItemsUpdateRequest(List<Item> items) {

    static final int MAX_ITEMS = 50;

    /** {@code MealItemUpdate}. */
    public record Item(UUID itemId, String displayName, BigDecimal amount, String unit) {}

    public static MealItemsUpdateRequest from(JsonNode node) {
        JsonNode items = BodyReader.lenient(node).get("items");
        if (items == null) {
            throw new RequestValidationError("items", "missing");
        }
        if (!items.isArray()) {
            throw new RequestValidationError("items", "list_type");
        }
        if (items.size() > MAX_ITEMS) {
            throw new RequestValidationError("items", "too_long");
        }
        List<Item> parsed = new ArrayList<>(items.size());
        for (JsonNode element : items) {
            BodyReader item = BodyReader.lenient(element);
            parsed.add(new Item(
                    itemId(item.get("itemId")),
                    MealRequestFields.text(item.get("displayName"), "displayName", 255),
                    MealRequestFields.amount(item.get("amount"), "amount"),
                    MealRequestFields.text(item.get("unit"), "unit", 32)));
        }
        if (parsed.isEmpty()) {
            throw new RequestValidationError("items", "too_short");
        }
        if (new HashSet<>(parsed.stream().map(Item::itemId).toList()).size() != parsed.size()) {
            throw new RequestValidationError("items", "value_error"); // "같은 itemId 가 두 번 이상 왔습니다."
        }
        return new MealItemsUpdateRequest(List.copyOf(parsed));
    }

    /** pydantic lax {@code uuid.UUID} — JSON 에서는 문자열만 온다. */
    private static UUID itemId(JsonNode node) {
        if (node == null) {
            throw new RequestValidationError("itemId", "missing");
        }
        if (!node.isString()) {
            throw new RequestValidationError("itemId", "uuid_type");
        }
        return PydanticUuidString.parse(node.asString())
                .orElseThrow(() -> new RequestValidationError("itemId", "uuid_parsing"));
    }
}
