package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.FeedbackTask;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.scoring.MealInput;
import com.dundunjigi.be.domain.scoring.MealTargets;
import com.dundunjigi.be.domain.scoring.RuleEngine;
import com.dundunjigi.be.domain.scoring.ScoreDisplay;
import com.dundunjigi.be.domain.scoring.Scores;
import com.dundunjigi.be.domain.scoring.StageProfile;
import com.dundunjigi.be.domain.scoring.StageProfiles;
import com.dundunjigi.be.repository.EvaluationRepository;
import com.dundunjigi.be.repository.EvaluationRepository.NutrientTotals;
import com.dundunjigi.be.repository.EvaluationRepository.StoredEvaluation;
import com.dundunjigi.be.repository.MealFeedbackRepository;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationSnapshotRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import com.dundunjigi.be.repository.UserRepository;
import com.dundunjigi.be.repository.UserStateRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 식사 확정과 평가 재조회. 정본 backend/app/services/evaluation/__init__.py. */
@Service
public class MealEvaluationService {
    private final MealRepository meals;
    private final MealItemRepository items;
    private final EvaluationRepository evaluations;
    private final MealFeedbackRepository feedback;
    private final MedicationSnapshotRepository snapshots;
    private final SatietyLogRepository satiety;
    private final UserRepository users;
    private final UserStateRepository states;
    private final TaskEnqueueRepository queue;
    private final Clock clock;

    public MealEvaluationService(MealRepository meals, MealItemRepository items, EvaluationRepository evaluations,
                                 MealFeedbackRepository feedback, MedicationSnapshotRepository snapshots,
                                 SatietyLogRepository satiety, UserRepository users, UserStateRepository states,
                                 TaskEnqueueRepository queue, Clock clock) {
        this.meals = meals;
        this.items = items;
        this.evaluations = evaluations;
        this.feedback = feedback;
        this.snapshots = snapshots;
        this.satiety = satiety;
        this.users = users;
        this.states = states;
        this.queue = queue;
        this.clock = clock;
    }

    public record Result(MealEvaluation view, int unmatchedItems, int itemsWithoutAmount) {}

    @Transactional
    public Result confirm(UUID userId, UUID mealId, int satietyAfterPct,
                          BiFunction<String, BigDecimal, NutritionInfo> publicNutrition) {
        // 피드백 워커와 같은 순서로 끼니 행을 먼저 잠근다.
        Meal meal = meals.findOwnedForUpdate(userId, mealId).orElseThrow(() -> new MealNotFoundException(mealId));
        requireConfirmable(meal);
        satiety.setSatietyAfter(UUID.randomUUID(), mealId, satietyAfterPct, OffsetDateTime.now(clock));

        MedicationStage stage = snapshots.findById(meal.getMedicationSnapshotId()).orElseThrow().getStage();
        StageProfile profile = StageProfiles.profileFor(stage);
        BigDecimal weight = states.weightAt(userId, meal.getEatenAt()).orElse(null);
        BigDecimal baseline = users.findById(userId).orElseThrow().getBaselineMealKcal();
        NutrientTotals totals = evaluations.sumNutrients(mealId);
        MealInput input = new MealInput(satietyAfterPct, totals.usableKcal(), baseline, totals.usableProteinG(),
                totals.usableFiberG(), totals.usableSodiumMg(), weight);
        Scores scores = RuleEngine.evaluate(profile, input);
        BigDecimal ratio = ScoreDisplay.roundedRatio(RuleEngine.intakeRatioPct(input.mealKcal(), baseline));
        StoredEvaluation previous = evaluations.findByMeal(mealId).orElse(null);
        boolean stale = meal.getStatus() != MealStatus.EVALUATED || previous == null
                || !sameValue(previous.quantityScore(), decimal(scores.quantity()))
                || !sameValue(previous.qualityScore(), decimal(scores.quality()))
                || !sameValue(previous.satietyScore(), decimal(scores.satiety()))
                || !sameValue(previous.intakeRatioPct(), ratio);

        evaluations.upsert(mealId, stage, scores, ratio);
        if (stale) {
            feedback.invalidateByMeal(mealId);
        }
        if (stale || feedback.findByMeal(mealId).filter(MealFeedbackRepository.StoredFeedback::hasText).isEmpty()) {
            queue.enqueue(FeedbackTask.TYPE, Map.of("mealId", mealId.toString()));
        }
        saveMealTotals(meal, publicNutrition);
        return render(meal, stage, scores, totals, RuleEngine.mealTargets(profile.daily(), weight), "PENDING");
    }

    @Transactional(readOnly = true)
    public Result get(UUID userId, UUID mealId) {
        Meal meal = meals.findOwned(userId, mealId).orElseThrow(() -> new MealNotFoundException(mealId));
        StoredEvaluation row = evaluations.findByMeal(mealId).orElse(null);
        if (row == null || meal.getStatus() != MealStatus.EVALUATED) {
            throw new ApiError(ErrorCode.NOT_CONFIRMED, "meal " + mealId + " 는 아직 확정되지 않았습니다.", 409);
        }
        MealScores stored = MealScores.of(row.quantityScore(), row.qualityScore(), row.satietyScore());
        Scores scores = new Scores(stored.quantity(), stored.quality(), stored.satiety());
        BigDecimal weight = states.weightAt(userId, meal.getEatenAt()).orElse(null);
        MealTargets targets = RuleEngine.mealTargets(StageProfiles.profileFor(row.stage()).daily(), weight);
        return render(meal, row.stage(), scores, evaluations.sumNutrients(mealId), targets, null);
    }

    private static void requireConfirmable(Meal meal) {
        if (meal.isSkipped()) {
            throw new ApiError(ErrorCode.CONFLICT, "식사 안 함으로 기록한 끼니는 확정하지 않습니다.", 409);
        }
        MealStatus status = meal.getStatus();
        if (status != MealStatus.REVIEW_REQUIRED && status != MealStatus.EVALUATED
                && !(status == MealStatus.ANALYZING && meal.isRecalculation())) {
            throw new ApiError(ErrorCode.CONFLICT, status + " 상태의 식사는 확정할 수 없습니다.", 409);
        }
    }

    private void saveMealTotals(Meal meal, BiFunction<String, BigDecimal, NutritionInfo> publicNutrition) {
        BigDecimal kcal = BigDecimal.ZERO;
        BigDecimal protein = BigDecimal.ZERO;
        BigDecimal fat = BigDecimal.ZERO;
        BigDecimal carb = BigDecimal.ZERO;
        BigDecimal fiber = BigDecimal.ZERO;
        BigDecimal sodium = BigDecimal.ZERO;
        for (MealItem item : items.findByMealId(meal.getId())) {
            NutritionInfo publicDb = item.getFoodRefId() == null ? null
                    : publicNutrition.apply(item.getFoodRefId(), MealEditing.resolvedAmount(item).amountG());
            NutritionInfo nutrition = MealService.itemNutrition(item, publicDb).nutrition();
            if (nutrition != null) {
                kcal = add(kcal, nutrition.kcal());
                protein = add(protein, nutrition.proteinG());
                fat = add(fat, nutrition.fatG());
                carb = add(carb, nutrition.carbG());
                fiber = add(fiber, nutrition.fiberG());
                sodium = add(sodium, nutrition.sodiumMg());
            }
        }
        meal.confirm(kcal, protein, fat, carb, fiber, sodium);
    }

    private static BigDecimal add(BigDecimal total, Double amount) {
        return amount == null ? total : total.add(BigDecimal.valueOf(amount));
    }

    private static BigDecimal decimal(Integer score) {
        return score == null ? null : BigDecimal.valueOf(score);
    }

    private static boolean sameValue(BigDecimal left, BigDecimal right) {
        return left == null || right == null ? left == right : left.compareTo(right) == 0;
    }

    private static Result render(Meal meal, MedicationStage stage, Scores scores, NutrientTotals totals,
                                 MealTargets targets, String feedbackStatus) {
        List<MealEvaluation.Nutrient> nutrients = List.of(
                nutrient("PROTEIN", "단백질", totals.usableProteinG(), targets.proteinG(), "g", false),
                nutrient("FIBER", "식이섬유", totals.usableFiberG(), targets.fiberG(), "g", false),
                nutrient("SODIUM", "나트륨", totals.usableSodiumMg(), targets.sodiumMg(), "mg", true));
        MealEvaluation.Evidence evidence = new MealEvaluation.Evidence("식품안전나라 식품영양성분DB",
                StageProfiles.STAGE_RULE_VERSION, StageProfiles.WEIGHT_PROFILE_VERSION,
                totals.counted() > 0 ? List.of("PUBLIC_DB") : List.of());
        MealEvaluation view = new MealEvaluation(meal.getId(), meal.getStatus(), stage, scores,
                StageProfiles.emphasisFor(stage), nutrients, evidence, feedbackStatus);
        return new Result(view, totals.unmatched(), totals.noAmount());
    }

    private static MealEvaluation.Nutrient nutrient(String code, String label, BigDecimal current,
                                                     BigDecimal target, String unit, boolean isLimit) {
        BigDecimal shown = ScoreDisplay.shownTarget(target);
        return new MealEvaluation.Nutrient(code, label, current, shown, unit,
                ScoreDisplay.nutrientState(current, shown, isLimit));
    }
}
