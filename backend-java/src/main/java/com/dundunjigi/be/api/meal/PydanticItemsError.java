package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.service.meal.MealRequestFields;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * POST /meals 의 {@code items} 를 {@code MealCreateFoodsRequest.model_validate({"items": value})} 처럼 검증하고, 실패하면
 * {@code errors()[0]} 을 {@code "{loc}: {msg}"} 로 돌려준다 (endpoints/meals.py::_parse_items). 메시지 · loc · 순서는 테스트
 * 이미지 pydantic 2.14.4 의 출력 그대로다 ({@code PydanticItemsErrorTest}).
 *
 * <ul>
 *   <li>리스트가 아니면 list_type. 50개를 넘으면 원소를 보기 전에 too_long 하나 ({@code not N} 은 실제 길이)
 *   <li>원소 순서 → 필드 선언 순서(foodRefId, amount, unit)로 첫 오류. loc 의 필드 이름은 별칭(foodRefId)
 *   <li>객체가 아닌 원소는 model_attributes_type ({@code CamelModel(from_attributes=True)})
 *   <li>모르는 키는 무시, 별칭과 snake_case 이름이 함께 오면 별칭
 *   <li>0개면 too_short (원소 오류가 있을 수 없을 때다)
 * </ul>
 */
public final class PydanticItemsError {

    static final int MAX_ITEMS = 50;
    static final int MAX_FOOD_REF_ID = 64;

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("missing", "Field required"),
            Map.entry("string_type", "Input should be a valid string"),
            Map.entry("string_too_short", "String should have at least 1 character"),
            Map.entry("string_too_long", "String should have at most " + MAX_FOOD_REF_ID + " characters"),
            Map.entry("decimal_parsing", "Input should be a valid decimal"),
            Map.entry("decimal_type", "Decimal input should be an integer, float, string or Decimal object"),
            Map.entry("finite", "Input should be a finite number"),
            Map.entry("greater_than", "Input should be greater than 0"),
            Map.entry("less_than_equal", "Input should be less than or equal to 999999.99"),
            Map.entry("value_error", "Value error, amount 는 반올림 후에도 0 보다 커야 합니다."));

    private PydanticItemsError() {}

    /** 첫 오류 메시지. 통과하면 empty. */
    public static Optional<String> firstError(JsonNode items) {
        return Optional.ofNullable(check(items).error());
    }

    /** 검증된 항목. 실패하면 {@code ApiError(VALIDATION_ERROR, "{loc}: {msg}", 422)} (Python HTTPException(422)). */
    public static List<SelectedFoodRequest> validate(JsonNode items) {
        Outcome o = check(items);
        if (o.error() != null) {
            throw new ApiError(ErrorCode.VALIDATION_ERROR, o.error(), 422);
        }
        return o.foods();
    }

    private record Outcome(List<SelectedFoodRequest> foods, String error) {
        static Outcome fail(String loc, String msg) {
            return new Outcome(null, loc + ": " + msg);
        }
    }

    private static Outcome check(JsonNode items) {
        if (items == null || !items.isArray()) {
            return Outcome.fail("items", "Input should be a valid list");
        }
        if (items.size() > MAX_ITEMS) {
            return Outcome.fail("items",
                    "List should have at most " + MAX_ITEMS + " items after validation, not " + items.size());
        }
        List<SelectedFoodRequest> foods = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            JsonNode e = items.get(i);
            String loc = "items." + i;
            if (!e.isObject()) {
                return Outcome.fail(loc, "Input should be a valid dictionary or object to extract fields from");
            }
            String foodRefId;
            BigDecimal amount;
            try {
                foodRefId = MealRequestFields.text(e.has("foodRefId") ? e.get("foodRefId") : e.get("food_ref_id"),
                        "foodRefId", MAX_FOOD_REF_ID);
                amount = MealRequestFields.amount(e.get("amount"), "amount");
            } catch (RequestValidationError err) {
                return Outcome.fail(loc + "." + err.field(), MESSAGES.get(err.kind()));
            }
            JsonNode unit = e.get("unit");
            if (unit == null) {
                return Outcome.fail(loc + ".unit", MESSAGES.get("missing"));
            }
            if (!unit.isString() || !(unit.asString().equals("g") || unit.asString().equals("ml"))) {
                return Outcome.fail(loc + ".unit", "Input should be 'g' or 'ml'");
            }
            foods.add(new SelectedFoodRequest(foodRefId, amount, unit.asString()));
        }
        if (foods.isEmpty()) {
            return Outcome.fail("items", "List should have at least 1 item after validation, not 0");
        }
        return new Outcome(List.copyOf(foods), null);
    }
}
