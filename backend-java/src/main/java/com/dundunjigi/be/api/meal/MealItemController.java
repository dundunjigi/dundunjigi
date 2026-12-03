package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.Grams;
import com.dundunjigi.be.service.meal.MealItemCreateRequest;
import com.dundunjigi.be.service.meal.MealItemCreated;
import com.dundunjigi.be.service.meal.MealItemDeleted;
import com.dundunjigi.be.service.meal.MealItemNotFoundException;
import com.dundunjigi.be.service.meal.MealItemsUpdateRequest;
import com.dundunjigi.be.service.meal.MealItemsUpdated;
import com.dundunjigi.be.service.meal.MealNotEditableException;
import com.dundunjigi.be.service.meal.MealNotFoundException;
import com.dundunjigi.be.service.meal.MealService;
import com.dundunjigi.be.service.meal.NutritionTarget;
import com.dundunjigi.be.service.meal.NutritionUpdateRequest;
import com.dundunjigi.be.service.meal.NutritionUpdated;
import com.dundunjigi.be.service.meal.ResolvedItemUpdate;
import com.dundunjigi.be.service.nutrition.FoodRefNotFoundException;
import com.dundunjigi.be.service.nutrition.NutritionMatch;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 확인 화면의 항목 추가 · 수정 · 삭제 · 영양정보. 정본 backend/app/api/v1/endpoints/meal_items.py.
 *
 * <p>검증 순서는 FastAPI 와 같다: JSON 문법(422) → X-User-Id(401) → 경로 · 본문(422) → 공공 DB 매칭 → 소유권(404) · 상태(409).
 * g 환산과 공공 DB 매칭은 서비스끼리 부르지 않으므로 여기서 미리 풀어 넘긴다 — PATCH 는 소유권 확인 전에 항목마다 찾는다
 * (Python 과 같다, 그래서 요청 항목 수에 상한이 있다).
 */
@RestController
@RequestMapping("/api/v1")
public class MealItemController {

    static final String NUTRITION_NOT_MATCHED_MESSAGE =
            "영양정보를 계산할 근거가 없습니다. 양을 g 으로 고치거나 직접 입력해 주세요.";

    private final MealService meals;
    private final NutritionSearchService nutrition;

    public MealItemController(MealService meals, NutritionSearchService nutrition) {
        this.meals = meals;
        this.nutrition = nutrition;
    }

    /** 사용자가 빠진 음식을 더한다 (201). matched 는 "영양정보가 함께 나가는가" — false 는 폴백 신호지 오류가 아니다. */
    @PostMapping("/meals/{mealId}/items")
    public ResponseEntity<ApiResponse<MealItemCreated>> add(@CurrentUserId UUID userId, @PathVariable String mealId,
                                                            @RequestBody JsonNode body) {
        UUID id = PydanticUuidString.parse(mealId).orElse(null);
        MealItemCreateRequest request = MealItemCreateRequest.from(body);
        UUID meal = requireUuid(id, "mealId");

        BigDecimal amountG = Grams.toGrams(request.amount(), request.unit());
        NutritionMatch match = nutrition.resolveMatch(request.displayName(), amountG).orElse(null);
        MealItemCreated created = guarded(() -> meals.addItem(userId, meal, request.displayName(), request.amount(),
                request.unit(), amountG, match == null ? null : match.foodRefId(),
                match == null ? null : match.nutrition()));
        return ResponseEntity.status(201).body(ApiResponse.ok(created));
    }

    /** 고친 항목만 통째로 교체한다. 하나라도 이 식사의 항목이 아니면 404 이고 아무것도 반영되지 않는다. */
    @PatchMapping("/meals/{mealId}/items")
    public ApiResponse<MealItemsUpdated> update(@CurrentUserId UUID userId, @PathVariable String mealId,
                                                @RequestBody JsonNode body) {
        UUID id = PydanticUuidString.parse(mealId).orElse(null);
        MealItemsUpdateRequest request = MealItemsUpdateRequest.from(body);
        UUID meal = requireUuid(id, "mealId");

        List<ResolvedItemUpdate> resolved = request.items().stream().map(item -> {
            BigDecimal amountG = Grams.toGrams(item.amount(), item.unit());
            String foodRefId = nutrition.resolveMatch(item.displayName(), amountG)
                    .map(NutritionMatch::foodRefId).orElse(null);
            return new ResolvedItemUpdate(item.itemId(), item.displayName(), item.amount(), item.unit(), amountG,
                    foodRefId);
        }).toList();
        return ApiResponse.ok(guarded(() -> meals.updateItems(userId, meal, resolved)));
    }

    /** hard delete. 마지막 항목도 지울 수 있다. 이미 지운 항목은 404 (멱등이 아니다). */
    @DeleteMapping("/meals/{mealId}/items/{itemId}")
    public ApiResponse<MealItemDeleted> delete(@CurrentUserId UUID userId, @PathVariable String mealId,
                                               @PathVariable String itemId) {
        UUID meal = requireUuid(PydanticUuidString.parse(mealId).orElse(null), "mealId");
        UUID item = requireUuid(PydanticUuidString.parse(itemId).orElse(null), "itemId");
        return ApiResponse.ok(guarded(() -> meals.deleteItem(userId, meal, item)));
    }

    /**
     * 영양정보 폴백의 마지막 단계 — 후보 선택({@code foodRefId}) 또는 직접 입력({@code manual}). 항목 확인 → 공공 DB 환산 →
     * 저장. 후보를 골랐는데 환산 근거가 없으면 200 + NUTRITION_NOT_MATCHED.
     */
    @PutMapping("/meals/{mealId}/items/{itemId}/nutrition")
    public ApiResponse<NutritionUpdated> setNutrition(@CurrentUserId UUID userId, @PathVariable String mealId,
                                                      @PathVariable String itemId, @RequestBody JsonNode body) {
        UUID mealUuid = PydanticUuidString.parse(mealId).orElse(null);
        UUID itemUuid = PydanticUuidString.parse(itemId).orElse(null);
        NutritionUpdateRequest request = NutritionUpdateRequest.from(body);
        UUID meal = requireUuid(mealUuid, "mealId");
        UUID item = requireUuid(itemUuid, "itemId");

        NutritionTarget target = guarded(() -> meals.nutritionTarget(userId, meal, item));

        // 직접 입력은 공공 DB 를 볼 필요가 없다 — 사용자가 적은 값이 곧 결과다
        NutritionInfo publicDb = null;
        String foodName = null;
        if (request.foodRefId() != null) {
            try {
                publicDb = nutrition.resolveByFoodRefId(request.foodRefId(), target.amountG());
                // 고른 후보의 DB 이름 — 항목의 화면 이름이 이것으로 바뀐다
                foodName = nutrition.foodNames(List.of(request.foodRefId())).get(request.foodRefId());
            } catch (FoodRefNotFoundException e) {
                throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
            }
        }
        NutritionInfo resolved = publicDb;
        String name = foodName;
        NutritionUpdated updated = guarded(() -> meals.setItemNutrition(userId, target, request.foodRefId(), name,
                request.manual(), resolved));

        if (!updated.matched()) {
            // 요청은 성공했고 항목도 바뀌었다 — 영양정보만 비어 있다 (명세서 에러 코드 표: 200 + 도메인 코드)
            return ApiResponse.okWithCode(updated, ErrorCode.NUTRITION_NOT_MATCHED, NUTRITION_NOT_MATCHED_MESSAGE);
        }
        return ApiResponse.ok(updated);
    }

    /** 경로 UUID — pydantic lax. 본문과 함께 검증하고(둘 다 422) 그 뒤에 던진다 (MedicationController.correct 와 같다). */
    private static UUID requireUuid(UUID id, String field) {
        if (id == null) {
            throw new RequestValidationError(field, "uuid_parsing");
        }
        return id;
    }

    /** 없는 · 남의 · 삭제된 식사와 이 식사에 없는 항목은 같은 404, 고칠 수 없는 상태는 409. 메시지는 그대로. */
    private static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (MealNotFoundException | MealItemNotFoundException e) {
            throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
        } catch (MealNotEditableException e) {
            throw new ApiError(ErrorCode.CONFLICT, e.getMessage(), 409);
        }
    }
}
