package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticInt;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.service.meal.MealEvaluation;
import com.dundunjigi.be.service.meal.MealEvaluationService;
import com.dundunjigi.be.service.meal.MealNotFoundException;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 식사 확정과 저장된 평가 조회. 정본 backend/app/api/v1/endpoints/evaluations.py. */
@RestController
@RequestMapping("/api/v1/meals/{mealId}")
public class MealEvaluationController {
    private static final String SATIETY_AFTER = "satietyAfterPct";

    private final MealEvaluationService evaluations;
    private final NutritionSearchService nutrition;

    public MealEvaluationController(MealEvaluationService evaluations, NutritionSearchService nutrition) {
        this.evaluations = evaluations;
        this.nutrition = nutrition;
    }

    @PostMapping("/confirm")
    public ApiResponse<MealEvaluation> confirm(@CurrentUserId UUID userId, @PathVariable String mealId,
                                              @RequestBody JsonNode body) {
        UUID id = parseMealId(mealId);
        Integer satiety = PydanticInt.parse(BodyReader.of(body, SATIETY_AFTER).get(SATIETY_AFTER), SATIETY_AFTER);
        if (satiety == null || satiety < 0 || satiety > 100) {
            throw new RequestValidationError(SATIETY_AFTER, satiety == null ? "required" : "range");
        }
        try {
            return respond(evaluations.confirm(userId, id, satiety, nutrition::resolveByFoodRefId));
        } catch (MealNotFoundException e) {
            throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
        }
    }

    @GetMapping("/evaluation")
    public ApiResponse<MealEvaluation> get(@CurrentUserId UUID userId, @PathVariable String mealId) {
        UUID id = parseMealId(mealId);
        try {
            return respond(evaluations.get(userId, id));
        } catch (MealNotFoundException e) {
            throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
        }
    }

    private static UUID parseMealId(String mealId) {
        return PydanticUuidString.parse(mealId)
                .orElseThrow(() -> new RequestValidationError("mealId", "uuid_parsing"));
    }

    private static ApiResponse<MealEvaluation> respond(MealEvaluationService.Result result) {
        List<String> reasons = new ArrayList<>(2);
        if (result.unmatchedItems() > 0) {
            reasons.add("영양정보를 찾지 못한 음식 " + result.unmatchedItems() + "개");
        }
        if (result.itemsWithoutAmount() > 0) {
            reasons.add("양을 g 으로 환산하지 못한 음식 " + result.itemsWithoutAmount() + "개");
        }
        if (reasons.isEmpty()) {
            return ApiResponse.ok(result.view());
        }
        return ApiResponse.okWithCode(result.view(), ErrorCode.NUTRITION_NOT_MATCHED,
                String.join(", ", reasons) + "는 합계에서 빠졌어요.");
    }
}
