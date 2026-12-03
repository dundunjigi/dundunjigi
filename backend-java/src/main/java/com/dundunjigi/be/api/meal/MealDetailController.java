package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.MealFeedbackSummary;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.AnalysisStep;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.service.feedback.FeedbackService;
import com.dundunjigi.be.service.meal.MealDetailService;
import com.dundunjigi.be.service.meal.MealNotFoundException;
import com.dundunjigi.be.service.meal.MealScores;
import com.dundunjigi.be.service.meal.MealService;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MealDetailController {
    private final MealDetailService details;
    private final NutritionSearchService nutrition;
    private final FeedbackService feedback;

    public MealDetailController(MealDetailService details, NutritionSearchService nutrition, FeedbackService feedback) {
        this.details = details;
        this.nutrition = nutrition;
        this.feedback = feedback;
    }

    @GetMapping("/api/v1/meals/{mealId}")
    public ApiResponse<MealDetail> detail(@CurrentUserId UUID userId, @PathVariable String mealId) {
        UUID id = PydanticUuidString.parse(mealId)
                .orElseThrow(() -> new RequestValidationError("mealId", "uuid_parsing"));
        MealDetailService.Detail detail;
        try {
            detail = details.find(userId, id);
        } catch (MealNotFoundException e) {
            throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
        }
        var meal = detail.meal();
        var status = meal.getStatus();
        var summary = status == MealStatus.EVALUATED ? feedback.mealSummary(id) : null;
        return ApiResponse.ok(new MealDetail(id, status, meal.isRecalculation(), meal.isSkipped(), detail.stage(),
                meal.getMealType(), detail.eatenAt(), detail.imageUrl(),
                MealEditing.steps(status, meal.isRecalculation(), meal.isSkipped()), null,
                detail.items().stream().map(this::itemDetail).toList(),
                detail.scores(), detail.nutrients(), detail.satiety(), summary));
    }

    private ItemDetail itemDetail(MealItem item) {
        var amount = MealEditing.resolvedAmount(item);
        String foodRefId = item.getFoodRefId();
        NutritionInfo fromDb = foodRefId == null ? null : nutrition.resolveByFoodRefId(foodRefId, amount.amountG());
        var resolved = MealService.itemNutrition(item, fromDb);
        return new ItemDetail(item.getId(), item.getDisplayName(), amount.amount(), amount.unit(), item.getConfidence(),
                resolved.nutrition() != null, resolved.source(), item.getConfirmedAmount() != null, resolved.nutrition());
    }

    public record ItemDetail(UUID itemId, String displayName, BigDecimal amount, String unit, BigDecimal confidence,
                             boolean matched, String nutritionSource, boolean userConfirmed, NutritionInfo nutrition) {}

    public record MealDetail(UUID mealId, MealStatus status, boolean isRecalculation, boolean skipped,
                             MedicationStage stage, MealType mealType, String eatenAt, String imageUrl,
                             List<AnalysisStep> steps, String clarifyQuestion, List<ItemDetail> items, MealScores scores,
                             List<MealDetailService.Nutrient> nutrients, MealDetailService.Satiety satiety,
                             MealFeedbackSummary feedback) {}
}
