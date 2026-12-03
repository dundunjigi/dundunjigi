package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SatietyLog;
import com.dundunjigi.be.domain.scoring.StageProfiles;
import com.dundunjigi.be.repository.EvaluationRepository;
import com.dundunjigi.be.repository.FeedbackMealWorkerRepository;
import com.dundunjigi.be.repository.FeedbackMealWorkerRepository.DaySummary;
import com.dundunjigi.be.repository.FeedbackMealWorkerRepository.MealRow;
import com.dundunjigi.be.repository.FeedbackMealWorkerRepository.SatietyCheckin;
import com.dundunjigi.be.repository.FeedbackMealWorkerRepository.Totals;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import com.dundunjigi.be.repository.UserStateRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Database stages of feedback.meal. The queue completes all writes and DONE in the same transaction. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class FeedbackMealWorkerService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FeedbackMealWorkerRepository feedback;
    private final EvaluationRepository evaluations;
    private final MealItemRepository items;
    private final SatietyLogRepository satiety;
    private final UserStateRepository userStates;
    private final FoodRefSearchRepository foods;

    public FeedbackMealWorkerService(FeedbackMealWorkerRepository feedback, EvaluationRepository evaluations,
                                     MealItemRepository items, SatietyLogRepository satiety,
                                     UserStateRepository userStates, FoodRefSearchRepository foods) {
        this.feedback = feedback;
        this.evaluations = evaluations;
        this.items = items;
        this.satiety = satiety;
        this.userStates = userStates;
        this.foods = foods;
    }

    /** No ORM entities leave the load transaction. A skipped meal has no scoring basis. */
    public record Context(UUID mealId, EvaluationBasis basis, Map<String, Object> request, String skipReason) {}

    public record EvaluationBasis(UUID id, MedicationStage stage, BigDecimal quantity, BigDecimal quality,
                                  BigDecimal satiety, BigDecimal intakeRatio) {}

    public Context load(UUID mealId, BiFunction<String, BigDecimal, NutritionInfo> resolveNutrition) {
        MealRow meal = feedback.findMeal(mealId, false).orElse(null);
        String reason = skipReason(meal);
        if (reason != null) {
            return new Context(mealId, null, null, reason);
        }

        EvaluationBasis basis = null;
        MedicationStage stage;
        if (meal.skipped()) {
            stage = feedback.snapshotStage(meal.snapshotId());
        } else {
            basis = scoringBasis(mealId);
            if (basis == null) {
                throw new IllegalStateException("Missing Q/Q/S evaluation for meal " + mealId);
            }
            stage = basis.stage();
        }

        LocalDate day = dayOf(meal);
        OffsetDateTime start = startOf(day);
        var totals = feedback.daySummary(meal.userId(), start, startOf(day.plusDays(1))).totals();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("scope", "MEAL");
        request.put("userId", meal.userId().toString());
        request.put("stage", stage.name());
        request.put("qqs", basis == null ? qqs(null, null, null) : qqs(basis.quantity(), basis.quality(), basis.satiety()));
        request.put("intake", intake(basis));
        request.put("mealId", mealId.toString());
        request.put("mealType", meal.type().name());
        request.put("skipped", meal.skipped());
        request.put("items", meal.skipped() ? List.of() : items.findByMealId(mealId).stream()
                .map(item -> itemPayload(item, resolveNutrition)).toList());
        request.put("satiety", meal.skipped() ? null : satietyPayload(mealId));
        request.put("previousMeals", earlierMeals(meal, start));
        request.put("dailyNutritionTotals", totalsPayload(totals));
        request.put("weightKg", userStates.weightAt(meal.userId(), meal.eatenAt())
                .map(BigDecimal::doubleValue).orElse(null));
        return new Context(mealId, basis, request, null);
    }

    public Map<String, Object> apply(Context ctx, Map<String, Object> result) {
        MealRow meal = feedback.findMeal(ctx.mealId(), true).orElse(null);
        String reason = skipReason(meal);
        if (reason != null) {
            return Map.of("skipped", reason);
        }
        // The evaluation id distinguishes a new evaluation after editing even when all scores match.
        if (meal.skipped() != (ctx.basis() == null)
                || (!meal.skipped() && !Objects.equals(ctx.basis(), scoringBasis(meal.id())))) {
            return Map.of("skipped", "EVALUATION_CHANGED");
        }

        SafetyStatus safety = safetyStatus(result.get("safetyStatus"));
        String body = (String) required(result, "body");
        String modelVersion = (String) required(result, "modelVersion");
        List<Map<String, Object>> suggestions = meal.type() == MealType.DINNER
                ? List.of() : suggestions(result.get("suggestions"));
        UUID mealFeedbackId = feedback.upsertMealFeedback(meal, body, (String) result.get("reasoning"),
                JSON.writeValueAsString(suggestions), modelVersion, safety);

        LocalDate date = dayOf(meal);
        OffsetDateTime end = startOf(date.plusDays(1));
        DaySummary summary = feedback.daySummary(meal.userId(), startOf(date), end);
        boolean publish = safety == SafetyStatus.SAFE && !feedback.hasLaterMeal(meal, end);
        SafetyStatus dailySafety = safety == SafetyStatus.SAFE && !publish ? SafetyStatus.REVIEW_REQUIRED : safety;
        UUID dailyFeedbackId = feedback.upsertDailyFeedback(meal.userId(), date, summary,
                publish ? body : null, publish ? modelVersion : null, dailySafety, publish);
        if (publish) {
            feedback.addSource(dailyFeedbackId, mealFeedbackId);
        }
        return Map.of("mealFeedbackId", mealFeedbackId.toString(), "dailyFeedbackId", dailyFeedbackId.toString(),
                "suggestionCount", suggestions == null ? 0 : suggestions.size());
    }

    private EvaluationBasis scoringBasis(UUID mealId) {
        return evaluations.findByMeal(mealId)
                .map(e -> new EvaluationBasis(e.id(), e.stage(), normalized(e.quantityScore()), normalized(e.qualityScore()),
                        normalized(e.satietyScore()), normalized(e.intakeRatioPct())))
                .orElse(null);
    }

    private static BigDecimal normalized(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }

    private static String skipReason(MealRow meal) {
        if (meal == null || meal.deletedAt() != null) {
            return "MEAL_NOT_FOUND";
        }
        return meal.status() == MealStatus.EVALUATED ? null : "MEAL_NOT_EVALUATED";
    }

    private static Object required(Map<String, Object> response, String key) {
        if (!response.containsKey(key)) {
            throw new IllegalArgumentException("AI response missing " + key);
        }
        return response.get(key);
    }

    private static SafetyStatus safetyStatus(Object value) {
        if (value instanceof String status) {
            for (SafetyStatus candidate : SafetyStatus.values()) {
                if (candidate.name().equals(status)) {
                    return candidate;
                }
            }
        }
        // AI output can contain sensitive text, and the queue persists exception messages.
        throw new IllegalArgumentException("Invalid AI safetyStatus");
    }

    private static LocalDate dayOf(MealRow meal) {
        return meal.eatenAt().atZoneSameInstant(PythonTime.KST).toLocalDate();
    }

    private static OffsetDateTime startOf(LocalDate date) {
        return date.atStartOfDay(PythonTime.KST).toOffsetDateTime();
    }

    private static Map<String, Object> intake(EvaluationBasis basis) {
        if (basis == null || basis.intakeRatio() == null) {
            return null;
        }
        var band = StageProfiles.profileFor(basis.stage()).quantity();
        return Map.of("ratioPct", basis.intakeRatio().setScale(1, RoundingMode.HALF_UP).doubleValue(),
                "rangePct", List.of(band.lo().doubleValue(), band.hi().doubleValue()));
    }

    private static Map<String, Object> qqs(BigDecimal quantity, BigDecimal quality, BigDecimal satiety) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("quantity", number(quantity));
        out.put("quality", number(quality));
        out.put("satiety", number(satiety));
        return out;
    }

    private static Map<String, Object> itemPayload(MealItem item,
                                                   BiFunction<String, BigDecimal, NutritionInfo> resolveNutrition) {
        var amount = MealEditing.resolvedAmount(item);
        Map<String, Object> out = itemAmount(item, amount);
        NutritionInfo publicDb = item.getFoodRefId() == null ? null
                : resolveNutrition.apply(item.getFoodRefId(), amount.amountG());
        out.put("nutrition", MealService.itemNutrition(item, publicDb).nutrition());
        return out;
    }

    private static Map<String, Object> itemAmount(MealItem item, MealEditing.ResolvedAmount amount) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("displayName", item.getDisplayName());
        out.put("amount", number(amount.amount()));
        out.put("unit", amount.unit());
        return out;
    }

    private Map<String, Object> satietyPayload(UUID mealId) {
        SatietyLog log = satiety.findByMealId(mealId).orElse(null);
        List<SatietyCheckin> checkins = feedback.checkins(mealId);
        if (log == null && checkins.isEmpty()) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("beforePct", log == null ? null : log.getSatietyBefore());
        out.put("afterPct", log == null ? null : log.getSatietyAfter());
        out.put("checkins", checkins);
        out.put("hungerReturnMinutes", log == null ? null : log.getHungerReturnMinutes());
        out.put("userComment", log == null ? null : log.getUserComment());
        return out;
    }

    private List<Map<String, Object>> earlierMeals(MealRow meal, OffsetDateTime start) {
        return feedback.earlierMeals(meal, start).stream().map(earlier -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("mealType", earlier.type().name());
            out.put("skipped", earlier.skipped());
            var scores = earlier.scores();
            out.put("qqs", qqs(scores.quantity(), scores.quality(), scores.satiety()));
            out.put("items", items.findByMealId(earlier.id()).stream()
                    .map(item -> itemAmount(item, MealEditing.resolvedAmount(item))).toList());
            out.put("nutritionTotals", totalsPayload(earlier.totals()));
            return out;
        }).toList();
    }

    private static NutritionInfo totalsPayload(Totals totals) {
        if (totals.kcal() == null && totals.proteinG() == null && totals.fatG() == null
                && totals.carbG() == null && totals.fiberG() == null && totals.sodiumMg() == null) {
            return null;
        }
        return new NutritionInfo(number(totals.kcal()), number(totals.proteinG()), number(totals.fatG()),
                number(totals.carbG()), number(totals.fiberG()), number(totals.sodiumMg()));
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    private List<Map<String, Object>> suggestions(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return null;
        }
        List<Map<String, Object>> stored = new ArrayList<>();
        Set<String> refIds = new HashSet<>();
        for (Object candidate : list) {
            if (candidate instanceof Map<?, ?> item) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("foodName", item.get("foodName"));
                out.put("advice", item.get("advice"));
                String refId = item.get("candidateFoodRefId") instanceof String id ? id : null;
                out.put("candidateFoodRefId", refId);
                if (refId != null) {
                    refIds.add(refId);
                }
                stored.add(out);
            }
        }
        Set<String> existingIds = foods.existingIds(refIds);
        for (Map<String, Object> item : stored) {
            if (item.get("candidateFoodRefId") instanceof String id && !existingIds.contains(id)) {
                item.put("candidateFoodRefId", null);
            }
        }
        return stored;
    }
}
