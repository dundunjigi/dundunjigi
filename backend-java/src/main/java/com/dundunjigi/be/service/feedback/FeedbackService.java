package com.dundunjigi.be.service.feedback;

import com.dundunjigi.be.core.text.PythonStrings;
import com.dundunjigi.be.domain.feedback.FeedbackSuggestion;
import com.dundunjigi.be.domain.feedback.FeedbackSuggestion.Nutrient;
import com.dundunjigi.be.domain.feedback.FeedbackTask;
import com.dundunjigi.be.domain.feedback.MealFeedbackSummary;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.repository.EvaluationRepository;
import com.dundunjigi.be.repository.FeedbackSatietyRepository;
import com.dundunjigi.be.repository.MealFeedbackRepository;
import com.dundunjigi.be.repository.MealFeedbackRepository.FeedbackJob;
import com.dundunjigi.be.repository.MealFeedbackRepository.FoodCard;
import com.dundunjigi.be.repository.MealFeedbackRepository.StoredFeedback;
import com.dundunjigi.be.repository.MealFeedbackRepository.TaskStatus;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import com.dundunjigi.be.service.feedback.FeedbackException.Reason;
import com.dundunjigi.be.service.feedback.MealFeedbackView.ExpectedSatiety;
import com.dundunjigi.be.service.feedback.MealFeedbackView.Status;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Meal feedback and check-ins. Matches backend/app/services/feedback.py. */
@Service
public class FeedbackService {
    private final MealRepository meals;
    private final MealFeedbackRepository feedback;
    private final EvaluationRepository evaluations;
    private final FeedbackSatietyRepository satiety;
    private final TaskEnqueueRepository queue;

    public FeedbackService(MealRepository meals, MealFeedbackRepository feedback, EvaluationRepository evaluations,
                           FeedbackSatietyRepository satiety, TaskEnqueueRepository queue) {
        this.meals = meals;
        this.feedback = feedback;
        this.evaluations = evaluations;
        this.satiety = satiety;
        this.queue = queue;
    }

    @Transactional(readOnly = true)
    public MealFeedbackView getFeedback(UUID userId, UUID mealId) {
        Meal meal = owned(meals.findOwned(userId, mealId), mealId);
        if (meal.getStatus() != MealStatus.EVALUATED) {
            return MealFeedbackView.empty(Status.PENDING, null);
        }
        return view(mealId, feedback.findByMeal(mealId).orElse(null));
    }

    /** The detail controller checks meal ownership and status before asking for the SAFE summary. */
    @Transactional(readOnly = true)
    public MealFeedbackSummary mealSummary(UUID mealId) {
        return feedback.findByMeal(mealId)
                .filter(row -> row.safetyStatus() == SafetyStatus.SAFE)
                .map(row -> new MealFeedbackSummary(row.body(), buildSuggestions(row.suggestions())))
                .orElse(null);
    }

    @Transactional
    public MealFeedbackView retryFeedback(UUID userId, UUID mealId) {
        requireConfirmed(userId, mealId);
        StoredFeedback row = feedback.findByMeal(mealId).orElse(null);
        if (row != null && row.hasText()) {
            return view(mealId, row);
        }
        TaskStatus status = feedback.latestTask(mealId).map(FeedbackJob::status).orElse(null);
        if (status == TaskStatus.PROCESSING) {
            return MealFeedbackView.empty(Status.GENERATING, null);
        }
        if (status != TaskStatus.PENDING) {
            queue.enqueue(FeedbackTask.TYPE, Map.of("mealId", mealId.toString()));
        }
        return MealFeedbackView.empty(Status.PENDING, null);
    }

    @Transactional
    public MealFeedbackView replaceSuggestion(UUID userId, UUID mealId, UUID cardId) {
        Meal meal = requireConfirmed(userId, mealId);
        FoodCard card = feedback.findCardForMeal(cardId, userId, mealId).orElseThrow(
                () -> new FeedbackException(Reason.NOT_FOUND, "food card " + cardId + " 를 찾을 수 없습니다."));

        // A satiety-only reconfirm keeps computed_at but creates a newer feedback task.
        OffsetDateTime changedAt = meal.isSkipped() ? meal.getCreatedAt()
                : evaluations.findByMeal(mealId).map(evaluation -> evaluation.computedAt()).orElse(null);
        OffsetDateTime regeneratedAt = feedback.latestTask(mealId).map(FeedbackJob::createdAt).orElse(null);
        if (changedAt == null || card.createdAt().isBefore(changedAt)
                || (regeneratedAt != null && card.createdAt().isBefore(regeneratedAt))) {
            throw new FeedbackException(Reason.CONFLICT, "끼니가 바뀌어 이 추천은 쓸 수 없습니다.");
        }
        StoredFeedback row = feedback.findByMeal(mealId)
                .filter(candidate -> candidate.safetyStatus() == SafetyStatus.SAFE && candidate.hasText())
                .orElseThrow(() -> new FeedbackException(Reason.CONFLICT, "끼니 피드백이 아직 준비되지 않았습니다."));

        var storedCard = JsonNodeFactory.instance.objectNode();
        storedCard.put("foodName", card.foodName());
        storedCard.put("advice", card.advice());
        storedCard.put("candidateFoodRefId", card.foodRefId());
        JsonNode suggestions = JsonNodeFactory.instance.arrayNode().add(storedCard);
        feedback.replaceSuggestions(mealId, suggestions);
        return view(mealId, new StoredFeedback(row.body(), row.reasoning(), suggestions, row.safetyStatus()));
    }

    @Transactional
    public SatietyCheckin addCheckin(UUID userId, UUID mealId, int offsetHours, int satietyPct,
                                   Integer hungerReturnMinutes, String comment) {
        owned(meals.findOwned(userId, mealId), mealId);
        UUID checkinId = satiety.upsertCheckin(mealId, offsetHours, satietyPct);
        String storedComment = comment == null || PythonStrings.strip(comment).isEmpty() ? null : comment;
        Integer storedMinutes = satiety.storeHungerReturn(mealId, hungerReturnMinutes, storedComment);
        return new SatietyCheckin(checkinId, mealId, offsetHours, satietyPct, storedMinutes);
    }

    private Meal requireConfirmed(UUID userId, UUID mealId) {
        Meal meal = owned(meals.findOwnedForUpdate(userId, mealId), mealId);
        if (meal.getStatus() != MealStatus.EVALUATED) {
            throw new FeedbackException(Reason.NOT_CONFIRMED, "meal " + mealId + " 는 아직 확정되지 않았습니다.");
        }
        return meal;
    }

    private static Meal owned(Optional<Meal> meal, UUID mealId) {
        return meal.orElseThrow(() -> new FeedbackException(Reason.NOT_FOUND, "meal " + mealId + " 를 찾을 수 없습니다."));
    }

    private MealFeedbackView view(UUID mealId, StoredFeedback row) {
        if (row == null || !row.hasText()) {
            Status status = feedback.latestTask(mealId).map(job -> switch (job.status()) {
                case PENDING -> Status.PENDING;
                case PROCESSING -> Status.GENERATING;
                case DONE, FAILED -> Status.FAILED;
            }).orElse(Status.PENDING);
            return MealFeedbackView.empty(status, null);
        }
        return switch (row.safetyStatus()) {
            case BLOCKED -> MealFeedbackView.empty(Status.READY, SafetyStatus.BLOCKED);
            case REVIEW_REQUIRED -> MealFeedbackView.empty(Status.PENDING, SafetyStatus.REVIEW_REQUIRED);
            case SAFE -> new MealFeedbackView(Status.READY, row.body(), row.reasoning(),
                    buildSuggestions(row.suggestions()), expectedSatiety(mealId), SafetyStatus.SAFE);
        };
    }

    private ExpectedSatiety expectedSatiety(UUID mealId) {
        BigDecimal score = evaluations.findByMeal(mealId).map(evaluation -> evaluation.satietyScore()).orElse(null);
        if (score == null) {
            return null;
        }
        // Python round on Decimal uses ties to even. No separate prediction is available.
        int current = score.setScale(0, RoundingMode.HALF_EVEN).intValueExact();
        return new ExpectedSatiety(current, current);
    }

    private List<FeedbackSuggestion> buildSuggestions(JsonNode stored) {
        if (stored == null || !stored.isArray()) {
            return List.of();
        }
        List<StoredSuggestion> valid = new ArrayList<>();
        Set<String> foodIds = new HashSet<>();
        for (JsonNode item : stored) {
            String name = text(item, "foodName");
            String advice = text(item, "advice");
            if (name == null || name.isEmpty() || advice == null || advice.isEmpty()) {
                continue;
            }
            String ref = text(item, "candidateFoodRefId");
            valid.add(new StoredSuggestion(name, advice, ref));
            if (ref != null) {
                foodIds.add(ref);
            }
        }
        Map<String, List<Nutrient>> nutrients = feedback.nutrientsByFoodRef(foodIds);
        return valid.stream().map(item -> new FeedbackSuggestion(item.foodName(), item.advice(),
                item.foodRefId() == null ? List.of() : nutrients.getOrDefault(item.foodRefId(), List.of()))).toList();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private record StoredSuggestion(String foodName, String advice, String foodRefId) {}
}
