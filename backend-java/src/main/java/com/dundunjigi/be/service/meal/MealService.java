package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.text.PythonRepr;
import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.Grams;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SatietyLog;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.domain.medication.MedicationSnapshot;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealListQueries;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.repository.MedicationSnapshotRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끼니 등록 · 목록 · 달력. 정본 backend/app/services/meal.py — create_meal · create_meal_from_foods ·
 * create_skipped_meal · list_meals · get_calendar.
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
    private final MealListQueries listQueries;
    private final FileStorage storage;
    private final Clock clock;

    public MealService(MealRepository meals, MealItemRepository items, SatietyLogRepository satietyLogs,
                       MedicationRecordRepository medicationRecords, MedicationSnapshotRepository snapshots,
                       TaskEnqueueRepository queue, MealListQueries listQueries, FileStorage storage, Clock clock) {
        this.meals = meals;
        this.items = items;
        this.satietyLogs = satietyLogs;
        this.medicationRecords = medicationRecords;
        this.snapshots = snapshots;
        this.queue = queue;
        this.listQueries = listQueries;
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
}
