package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.text.PythonRepr;
import com.dundunjigi.be.core.text.PythonStrings;
import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.FeedbackTask;
import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.domain.meal.Grams;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealItemSource;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SatietyLog;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.domain.meal.UserCorrection;
import com.dundunjigi.be.domain.medication.MedicationSnapshot;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealListQueries;
import com.dundunjigi.be.repository.MealRecalculationRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.repository.MedicationSnapshotRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import com.dundunjigi.be.repository.UserCorrectionRepository;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끼니 등록 · 목록 · 달력. 정본 backend/app/services/meal.py — create_meal · create_meal_from_foods ·
 * create_skipped_meal · list_meals · get_calendar, 확인 화면 편집 add_item · update_items · get_nutrition_target ·
 * set_item_nutrition · delete_item.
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

    private final MealRepository meals;
    private final MealItemRepository items;
    private final SatietyLogRepository satietyLogs;
    private final MedicationRecordRepository medicationRecords;
    private final MedicationSnapshotRepository snapshots;
    private final TaskEnqueueRepository queue;
    private final MealListQueries listQueries;
    private final UserCorrectionRepository corrections;
    private final MealRecalculationRepository recalculation;
    private final FileStorage storage;
    private final Clock clock;

    public MealService(MealRepository meals, MealItemRepository items, SatietyLogRepository satietyLogs,
                       MedicationRecordRepository medicationRecords, MedicationSnapshotRepository snapshots,
                       TaskEnqueueRepository queue, MealListQueries listQueries,
                       UserCorrectionRepository corrections, MealRecalculationRepository recalculation,
                       FileStorage storage, Clock clock) {
        this.meals = meals;
        this.items = items;
        this.satietyLogs = satietyLogs;
        this.medicationRecords = medicationRecords;
        this.snapshots = snapshots;
        this.queue = queue;
        this.listQueries = listQueries;
        this.corrections = corrections;
        this.recalculation = recalculation;
        this.storage = storage;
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

    /** 삭제된 끼니는 목록에서 빠지고 관련 행은 유지한다. */
    @Transactional
    public MealDeleted deleteMeal(UUID userId, UUID mealId) {
        OffsetDateTime deletedAt = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        if (meals.softDeleteOwned(userId, mealId, deletedAt) == 0) {
            throw new MealNotFoundException(mealId);
        }
        return new MealDeleted(mealId, PythonTime.kstIso(deletedAt), List.of());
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
        queue.enqueue(FeedbackTask.TYPE, payload);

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

    /**
     * list_meals — cursor 이후의 식사를 최신순으로 {@code limit} 개. {@code limit + 1} 개를 읽어 다음 페이지가 있는지 본다.
     * cursor 가 깨졌으면 400 (라우터가 ValueError 를 400 으로 바꾼다).
     *
     * <p>naive cursor 시각은 UTC 로 읽는다 — Python 은 그 값을 {@code timestamp without time zone} 으로 넘기고 Postgres 가
     * 세션 TimeZone(UTC)으로 해석한다. JDBC 세션 TimeZone 은 JVM 기본값을 따르므로 여기서 UTC 로 못박는다.
     */
    @Transactional(readOnly = true)
    public MealList list(UUID userId, String cursor, int limit) {
        OffsetDateTime before = null;
        UUID beforeId = null;
        if (cursor != null) {
            MealCursor.Cursor c;
            try {
                c = MealCursor.decode(cursor);
            } catch (IllegalArgumentException e) {
                throw new ApiError(ErrorCode.BAD_REQUEST, e.getMessage(), 400);
            }
            PyDateTime at = c.eatenAt();
            before = at.offset() == null ? at.local().atOffset(ZoneOffset.UTC) : at.toOffsetDateTime();
            beforeId = c.id();
        }

        List<MealListQueries.ListRow> rows = listQueries.list(userId, limit + 1, before, beforeId);
        boolean hasMore = rows.size() > limit;
        if (hasMore) {
            rows = rows.subList(0, limit);
        }

        Map<UUID, String> names = listQueries.displayNames(rows.stream().map(MealListQueries.ListRow::id).toList());
        List<MealListItem> items = new ArrayList<>(rows.size());
        for (MealListQueries.ListRow r : rows) {
            items.add(new MealListItem(r.id(), r.mealType(), PythonTime.kstIso(r.eatenAt()), r.stage(),
                    names.getOrDefault(r.id(), ""),
                    r.imageKey() == null ? null : storage.clientUrl(r.imageKey()),
                    MealScores.ofEvaluation(r.quantity(), r.quality(), r.satiety()),
                    r.skipped()));
        }

        String nextCursor = null;
        if (hasMore && !rows.isEmpty()) {
            MealListQueries.ListRow last = rows.get(rows.size() - 1);
            nextCursor = MealCursor.encode(last.eatenAt(), last.id());
        }
        return new MealList(items, nextCursor, hasMore);
    }

    /**
     * get_calendar — KST 날짜별 집계와 그 달 전체 요약. {@code month} 는 라우터 정규식({@code ^\d{4}-(0[1-9]|1[0-2])$})을
     * 통과한 값이고 응답에 그대로 돌려준다.
     */
    @Transactional(readOnly = true)
    public MealCalendar calendar(UUID userId, String month) {
        OffsetDateTime[] range = monthRange(month);
        OffsetDateTime start = range[0];
        OffsetDateTime end = range[1];

        Map<String, MedicationStage> stageByDay = listQueries.dayStages(userId, start, end);
        List<CalendarDay> days = new ArrayList<>();
        for (MealListQueries.DayRow row : listQueries.calendarDays(userId, start, end)) {
            days.add(new CalendarDay(row.day(), row.count(), row.mealTypes(),
                    row.skippedMealTypes() == null ? List.of() : row.skippedMealTypes(),
                    stageByDay.get(row.day())));
        }

        MealListQueries.SummaryRow s = listQueries.summary(userId, start, end);
        return new MealCalendar(month, days, new CalendarSummary(s.totalMeals(),
                MealScores.of(s.avgQuantity(), s.avgQuality(), s.avgSatiety())));
    }

    /**
     * _parse_month_range — KST 그 달 1일 0시 ~ 다음 달 1일 0시. {@code int()} 는 유니코드 숫자를 받는다.
     * {@code datetime(year, mon, 1, tzinfo=KST)} 가 못 만드는 연도(0 · 10000)는 Python ValueError 메시지 그대로 400.
     * 시각은 Asia/Seoul 규칙(과거 오프셋 · 서머타임 포함)으로 만든다 — Python ZoneInfo 와 같다.
     */
    static OffsetDateTime[] monthRange(String month) {
        String[] parts = month.split("-", -1);
        BigInteger year = parts.length == 2 ? pythonInt(parts[0]) : null;
        BigInteger mon = parts.length == 2 ? pythonInt(parts[1]) : null;
        if (year == null || mon == null || mon.signum() < 1 || mon.compareTo(BigInteger.valueOf(12)) > 0) {
            throw new ApiError(ErrorCode.BAD_REQUEST,
                    "잘못된 month 형식입니다: " + PythonRepr.reprString(month) + " (YYYY-MM 이어야 함)", 400);
        }
        int m = mon.intValue();
        OffsetDateTime start = kstMidnight(year, m);
        OffsetDateTime end = m == 12 ? kstMidnight(year.add(BigInteger.ONE), 1) : kstMidnight(year, m + 1);
        return new OffsetDateTime[] {start, end};
    }

    private static OffsetDateTime kstMidnight(BigInteger year, int mon) {
        if (year.signum() < 1 || year.compareTo(BigInteger.valueOf(9999)) > 0) {
            throw new ApiError(ErrorCode.BAD_REQUEST, "year " + year + " is out of range", 400);
        }
        // 0시가 서머타임 공백이면 공백만큼 뒤로 민다 — Python fold=0 (공백 앞 오프셋)과 같은 순간이다
        return ZonedDateTime.of(LocalDateTime.of(year.intValue(), mon, 1, 0, 0), PythonTime.KST).toOffsetDateTime();
    }

    /** 숫자만(유니코드 Nd)으로 된 문자열의 {@code int()}. 정규식을 통과한 값만 오므로 부호 · 공백 · 밑줄은 다루지 않는다. */
    private static BigInteger pythonInt(String s) {
        if (s.isEmpty()) {
            return null;
        }
        StringBuilder ascii = new StringBuilder(s.length());
        for (int cp : s.codePoints().toArray()) {
            if (Character.getType(cp) != Character.DECIMAL_DIGIT_NUMBER) {
                return null;
            }
            ascii.append((char) ('0' + Character.digit(cp, 10)));
        }
        return new BigInteger(ascii.toString());
    }

    // ---------- 확인 화면 편집 — add_item · update_items · set_item_nutrition · delete_item ----------
    //
    // 네 경로가 같은 순서다: 관문(editableMeal) → 바꾸기 → markRecalculating → 커밋. 비동기 작업은 만들지 않는다 —
    // 재채점은 사용자가 [확인] 을 누를 때 confirm 이 한다. 행 잠금도 없다 (Python 과 같다). g 환산 · 공공 DB 매칭은
    // 서비스끼리 부르지 않으므로 api 가 미리 풀어 넘긴다.

    /** add_item — 사용자가 직접 넣은 음식. matched 는 "영양정보가 나가는가" 다 (링크는 그와 별개로 남는다). */
    @Transactional
    public MealItemCreated addItem(UUID userId, UUID mealId, String displayName, BigDecimal amount, String unit,
                                   BigDecimal amountG, String foodRefId, NutritionInfo nutrition) {
        Meal meal = editableMeal(userId, mealId);
        MealItem item = items.save(MealItem.user(meal.getId(), displayName, amount, unit, amountG, foodRefId));
        markRecalculating(meal);
        return new MealItemCreated(item.getId(), nutrition != null, nutrition, meal.getStatus(),
                meal.isRecalculation());
    }

    /**
     * update_items — 전부 되거나 전부 안 되거나. 빠진 id 를 먼저 전부 확인하고(요청 순서로 메시지에), 그다음 고친다.
     * 이름이 그대로면 기존 링크를 지키고(없으면 새 매칭), 이름을 바꿨으면 새 매칭 + confidence 를 비운다. 실제로 고쳤을
     * 때만(공백 · 자릿수 · 단위 표기 차이는 아니다) 직접 입력을 비우고, AI 항목이면 user_corrections 를 남긴다.
     */
    @Transactional
    public MealItemsUpdated updateItems(UUID userId, UUID mealId, List<ResolvedItemUpdate> resolved) {
        Meal meal = editableMeal(userId, mealId);

        Map<UUID, MealItem> byId = new HashMap<>();
        for (MealItem item : items.findByMealIdAndIdIn(meal.getId(),
                resolved.stream().map(ResolvedItemUpdate::itemId).toList())) {
            byId.put(item.getId(), item);
        }
        List<String> missing = resolved.stream()
                .map(ResolvedItemUpdate::itemId)
                .filter(id -> !byId.containsKey(id))
                .map(UUID::toString)
                .toList();
        if (!missing.isEmpty()) {
            throw new MealItemNotFoundException("item " + String.join(", ", missing) + " 는 이 식사의 항목이 아닙니다.");
        }

        for (ResolvedItemUpdate update : resolved) {
            MealItem item = byId.get(update.itemId());
            boolean renamed = !PythonStrings.strip(item.getDisplayName()).equals(update.displayName());

            // 반영 전 값은 지금 잡는다 — applyUserEdit 뒤에 읽으면 방금 쓴 값이다
            MealEditing.ResolvedAmount stored = MealEditing.resolvedAmount(item);
            Map<String, String> before = new LinkedHashMap<>();
            before.put("displayName", item.getDisplayName());
            before.put("amountG", MealEditing.asText(stored.amountG()));
            before.put("confidence", MealEditing.asText(item.getConfidence()));
            before.put("amount", MealEditing.asText(stored.amount()));
            before.put("unit", stored.unit());
            Map<String, String> after = new LinkedHashMap<>();
            after.put("displayName", update.displayName());
            after.put("amountG", MealEditing.asText(update.amountG()));
            after.put("amount", MealEditing.asText(update.amount()));
            after.put("unit", update.unit());

            item.applyUserEdit(update.displayName(), update.amount(), update.unit(), update.amountG(),
                    renamed || item.getFoodRefId() == null ? update.foodRefId() : item.getFoodRefId(),
                    renamed ? null : item.getConfidence());

            boolean changed = renamed
                    || !MealEditing.amountKey(stored.amountG(), stored.amount(), stored.unit())
                            .equals(MealEditing.amountKey(update.amountG(), update.amount(), update.unit()));
            if (changed) {
                item.clearManual();
            }
            if (item.getSource() == MealItemSource.MODEL && changed) {
                corrections.save(new UserCorrection(item.getId(), before, after));
            }
        }

        markRecalculating(meal);
        return new MealItemsUpdated(meal.getStatus(), meal.isRecalculation(), MealEditing.RECALCULATION_STEPS);
    }

    /**
     * get_nutrition_target — 형제 경로와 같은 관문. Python 은 엔티티를 들고 나가 같은 세션에서 반영하지만, 여기서는 id 와
     * 환산용 g 값만 내보내고 {@link #setItemNutrition} 이 다시 읽는다 (그 사이 api 가 공공 DB 환산을 한다).
     */
    @Transactional(readOnly = true)
    public NutritionTarget nutritionTarget(UUID userId, UUID mealId, UUID itemId) {
        Meal meal = editableMeal(userId, mealId);
        MealItem item = ownedItem(meal, itemId);
        return new NutritionTarget(meal.getId(), item.getId(), MealEditing.resolvedAmount(item).amountG());
    }

    /**
     * set_item_nutrition — 후보를 고르면 링크 · 이름이 그 음식이 되고, 직접 입력은 링크 · 이름을 지킨다. 이전 직접 입력은
     * 새 값이 그 자리를 채울 때만(직접 입력 또는 환산된 후보) 지운다.
     *
     * <p>두 번째 트랜잭션이라 관문과 항목을 다시 확인한다. 그 사이 항목이 사라졌으면 404 다 — Python 은 한 세션이라 이 틈이
     * 없다 (의도적 차이 후보).
     */
    @Transactional
    public NutritionUpdated setItemNutrition(UUID userId, NutritionTarget target, String foodRefId, String foodName,
                                             ManualNutrition manual, NutritionInfo publicDb) {
        Meal meal = editableMeal(userId, target.mealId());
        MealItem item = ownedItem(meal, target.itemId());

        item.setFoodRefId(foodRefId != null ? foodRefId : item.getFoodRefId());
        if (foodRefId != null && foodName != null) {
            item.setDisplayName(foodName);
        }
        if (manual != null) {
            item.setManual(manual.kcal(), manual.proteinG(), manual.fatG(), manual.carbG(), manual.fiberG(),
                    manual.sodiumMg());
        } else if (publicDb != null) {
            item.clearManual();
        }
        markRecalculating(meal);

        ItemNutrition result = itemNutrition(item, publicDb);
        return new NutritionUpdated(item.getId(), result.nutrition() != null, result.source(), result.nutrition(),
                meal.getStatus(), meal.isRecalculation());
    }

    /**
     * delete_item — 마지막 항목도 지울 수 있다. user_corrections 는 FK CASCADE 로 함께 지워진다. 항목을 먼저 확인하므로
     * 같은 항목을 차례로 두 번 지우면 두 번째는 404 다. 동시에 지우면 둘 다 확인을 통과하고 벌크 DELETE 하나가 0 행이라
     * 둘 다 성공이다 (Python 도 둘 다 200).
     */
    @Transactional
    public MealItemDeleted deleteItem(UUID userId, UUID mealId, UUID itemId) {
        Meal meal = editableMeal(userId, mealId);
        ownedItem(meal, itemId);
        items.deleteInMeal(meal.getId(), itemId);
        markRecalculating(meal);
        return new MealItemDeleted(meal.getStatus(), meal.isRecalculation());
    }

    /** _editable_meal — 네 경로의 유일한 관문. 없는 · 남의 · 삭제된 식사는 전부 같은 404. */
    private Meal editableMeal(UUID userId, UUID mealId) {
        Meal meal = meals.findOwned(userId, mealId).orElseThrow(() -> new MealNotFoundException(mealId));
        if (!MealEditing.isEditable(meal.isSkipped(), meal.getStatus(), meal.isRecalculation())) {
            throw new MealNotEditableException(MealEditing.notEditableMessage(meal.isSkipped(), meal.getStatus()));
        }
        return meal;
    }

    private MealItem ownedItem(Meal meal, UUID itemId) {
        return items.findByMealIdAndId(meal.getId(), itemId).orElseThrow(
                () -> new MealItemNotFoundException("item " + itemId + " 는 이 식사의 항목이 아닙니다."));
    }

    /** crud.mark_recalculating — 상태 · 합계를 되돌리고 낡은 평가 행을 지운다 (상태를 안 보는 쿼리가 무효 점수를 내보내지 않게). */
    private void markRecalculating(Meal meal) {
        meal.markRecalculating();
        recalculation.deleteEvaluation(meal.getId());
    }

    /** item_nutrition 의 결과 — (nutrition, nutritionSource). */
    public record ItemNutrition(NutritionInfo nutrition, String source) {}

    /**
     * item_nutrition — 직접 입력이 하나라도 있으면 USER_INPUT(환산하지 않는다), 없고 공공 DB 환산이 있으면 PUBLIC_DB, 둘 다
     * 없으면 (null, null). 직접 입력은 엔티티 필드에서 읽는다 — 방금 넣은 요청값(BigDecimal)이 그대로 있어 Python 이 커밋
     * 뒤에 읽는 값과 같다 (DB 반올림 전).
     */
    public static ItemNutrition itemNutrition(MealItem item, NutritionInfo publicDb) {
        BigDecimal[] manual = {item.getManualKcal(), item.getManualProteinG(), item.getManualFatG(),
                item.getManualCarbG(), item.getManualFiberG(), item.getManualSodiumMg()};
        if (Arrays.stream(manual).anyMatch(v -> v != null)) {
            return new ItemNutrition(new NutritionInfo(asDouble(manual[0]), asDouble(manual[1]), asDouble(manual[2]),
                    asDouble(manual[3]), asDouble(manual[4]), asDouble(manual[5])), "USER_INPUT");
        }
        if (publicDb != null) {
            return new ItemNutrition(publicDb, "PUBLIC_DB");
        }
        return new ItemNutrition(null, null);
    }

    private static Double asDouble(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
