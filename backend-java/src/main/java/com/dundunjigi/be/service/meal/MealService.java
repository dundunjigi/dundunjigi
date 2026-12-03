package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.domain.meal.Grams;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SatietyLog;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.domain.medication.MedicationSnapshot;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.repository.MedicationSnapshotRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끼니 등록. 정본 backend/app/services/meal.py — create_meal · create_meal_from_foods · create_skipped_meal.
 *
 * <p>각 메서드가 한 트랜잭션이다: 스냅샷 · 끼니 · 식전 포만감 · 항목 · 작업 등록이 함께 커밋되거나 함께 사라진다.
 * 사진 저장은 트랜잭션 밖(api)에서 먼저 한다. 사용자가 없으면 FK 위반({@code DataIntegrityViolationException})이
 * 그대로 나간다 — Python 도 IntegrityError 로 500 이다.
 *
 * <p>{@code crud.medication} 을 직접 읽는 건 서비스끼리 참조가 아니다 (Python 의 같은 판단).
 */
@Service
public class MealService {

    /** worker/jobs/analyze_meal — AnalyzeMealJob.TYPE 과 같다 (service 는 worker 를 참조하지 않는다). */
    static final String ANALYZE_TASK_TYPE = "meal.analyze";
    /** crud.feedback.FEEDBACK_TASK_TYPE. */
    static final String FEEDBACK_TASK_TYPE = "feedback.meal";

    private final MealRepository meals;
    private final MealItemRepository items;
    private final SatietyLogRepository satietyLogs;
    private final MedicationRecordRepository medicationRecords;
    private final MedicationSnapshotRepository snapshots;
    private final TaskEnqueueRepository queue;
    private final Clock clock;

    public MealService(MealRepository meals, MealItemRepository items, SatietyLogRepository satietyLogs,
                       MedicationRecordRepository medicationRecords, MedicationSnapshotRepository snapshots,
                       TaskEnqueueRepository queue, Clock clock) {
        this.meals = meals;
        this.items = items;
        this.satietyLogs = satietyLogs;
        this.medicationRecords = medicationRecords;
        this.snapshots = snapshots;
        this.queue = queue;
        this.clock = clock;
    }

    /** create_meal — 사진 끼니. 분석 작업을 큐에 넣는다. 큐에는 URL 이 아니라 image_key 만 싣는다. */
    @Transactional
    public MealCreated createPhotoMeal(UUID userId, MealType type, PyDateTime eatenAt, String imageKey,
                                       Integer satietyBeforePct) {
        Inserted inserted = insertMeal(userId, type, eatenAt, imageKey, null, satietyBeforePct, false);
        Meal meal = inserted.meal();

        LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
        payload.put("mealId", meal.getId().toString());
        payload.put("mealType", type.name());
        payload.put("eatenAt", eatenAt.isoformat());
        payload.put("stage", inserted.snapshot().getStage().name());
        payload.put("imageKey", imageKey);
        queue.enqueue(ANALYZE_TASK_TYPE, payload);

        return new MealCreated(meal.getId(), meal.getStatus(), MealEditing.INITIAL_ANALYSIS_STEPS,
                MealEditing.POLL_INTERVAL_MS, MealEditing.TIMEOUT_MS);
    }

    /** create_meal_from_foods — 고른 음식. AI 분석을 거치지 않고 곧바로 확인 화면(REVIEW_REQUIRED)이다. */
    @Transactional
    public MealCreated createFromFoods(UUID userId, MealType type, PyDateTime eatenAt, Integer satietyBeforePct,
                                       List<SelectedFood> foods) {
        Meal meal = insertMeal(userId, type, eatenAt, null, MealEditing.summarizeFoods(foods), satietyBeforePct,
                false).meal();
        for (SelectedFood food : foods) {
            items.save(MealItem.user(meal.getId(), food.displayName(), food.amount(), food.unit(),
                    Grams.toGrams(food.amount(), food.unit()), food.foodRefId()));
        }
        meal.setStatus(MealStatus.REVIEW_REQUIRED);

        return new MealCreated(meal.getId(), meal.getStatus(),
                MealEditing.steps(meal.getStatus(), meal.isRecalculation(), false), null, null);
    }

    /** create_skipped_meal — 식사 안 함. 곧바로 EVALUATED 이고, 끼니 피드백 작업을 같은 트랜잭션으로 넣는다. */
    @Transactional
    public MealCreated createSkipped(UUID userId, MealType type, PyDateTime eatenAt) {
        Meal meal = insertMeal(userId, type, eatenAt, null, null, null, true).meal();
        meal.setStatus(MealStatus.EVALUATED);

        LinkedHashMap<String, Object> payload = new LinkedHashMap<>();
        payload.put("mealId", meal.getId().toString());
        queue.enqueue(FEEDBACK_TASK_TYPE, payload);

        return new MealCreated(meal.getId(), meal.getStatus(),
                MealEditing.steps(meal.getStatus(), meal.isRecalculation(), true), null, null);
    }

    /** _insert_meal — 그 시점의 투약 스냅샷(값 복사) + 끼니 + (있으면) 식전 포만감. */
    private Inserted insertMeal(UUID userId, MealType type, PyDateTime eatenAt, String imageKey, String rawText,
                                Integer satietyBeforePct, boolean skipped) {
        MedicationSnapshot snapshot = snapshots.save(
                MedicationSnapshot.of(userId, medicationRecords.findByUserIdAndEffectiveToIsNull(userId).orElse(null)));
        Meal meal = meals.save(new Meal(userId, snapshot.getId(), type, eatenAt.toOffsetDateTime(), imageKey, rawText,
                skipped));
        if (satietyBeforePct != null) {
            satietyLogs.save(new SatietyLog(meal.getId(), satietyBeforePct, OffsetDateTime.now(clock)));
        }
        return new Inserted(meal, snapshot);
    }

    private record Inserted(Meal meal, MedicationSnapshot snapshot) {}
}
