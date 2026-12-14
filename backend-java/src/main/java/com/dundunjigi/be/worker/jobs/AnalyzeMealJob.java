package com.dundunjigi.be.worker.jobs;

import static java.util.stream.Collectors.toSet;

import com.dundunjigi.be.core.auth.PythonUuid;
import com.dundunjigi.be.domain.meal.Grams;
import com.dundunjigi.be.domain.meal.MealForAnalysis;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.NewModelItem;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.infra.queue.NonRetryableException;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.service.meal.MealAnalysisService;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import com.dundunjigi.be.worker.Job;
import com.dundunjigi.be.worker.Skip;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code meal.analyze} — 사진 · 텍스트에서 음식을 인식해 {@code meal_items} 에 저장한다. 정본 backend/app/worker/jobs/analyze_meal.py.
 *
 * <p>{@code ANALYZING → REVIEW_REQUIRED}. 음식을 하나도 못 알아봤거나 AI 가 끝내 실패하면 {@code FAILED} 다.
 * <ol>
 *   <li>load: 식사를 읽는다. 행이 없으면 던진다. 지운 식사 · ANALYZING 이 아닌 식사 · 재계산 대기 식사는 건너뛴다
 *   <li>callAi: AI 호출 + 응답 검증({@link ResponseParser}). DB 쓰기보다 먼저 전부 끝낸다
 *   <li>onAiError: 마지막 시도 전이면 던져 큐의 재시도에 맡기고, 마지막이거나 재시도해도 같은 실패(AI 4xx)면 FAILED
 *   <li>apply: 식사를 잠그고 다시 본 뒤 쓴다. 항목이 없으면 FAILED. 후보 id 는 실재하는 것만, 아니면 이름 검색 1위.
 *       후보 확인 · 이름 매칭과 기존 MODEL 항목 교체를 SAVEPOINT 안에서 하고 REVIEW_REQUIRED
 * </ol>
 * {@code safetyStatus} 는 상태 판단에 쓰지 않는다 — raw_ai_result 에만 남는다. 로그에는 mealId · 개수 · safetyStatus ·
 * 예외 클래스명만 남긴다 (음식명 · 이미지 키 · 예외 메시지 금지).
 */
@Component
public class AnalyzeMealJob implements Job<AnalyzeMealContext, Analysis> {

    public static final String TYPE = "meal.analyze";

    private static final Logger log = LoggerFactory.getLogger("worker.analyze_meal");
    private static final JsonMapper RAW_JSON = JsonMapper.builder().build();

    private final MealAnalysisService meals;
    private final NutritionSearchService nutrition;
    private final FileStorage storage;
    private final QueueProperties queue;

    public AnalyzeMealJob(MealAnalysisService meals, NutritionSearchService nutrition, FileStorage storage,
                          QueueProperties queue) {
        this.meals = meals;
        this.nutrition = nutrition;
        this.storage = storage;
        this.queue = queue;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Object load(ClaimedTask task) {
        // mealId 가 없거나 UUID 가 아니면 Python uuid.UUID(body["mealId"]) 처럼 던진다
        UUID mealId = PythonUuid.parse((String) required(task.payload(), "mealId"));
        MealForAnalysis meal = meals.find(mealId)
                .orElseThrow(() -> new IllegalStateException("식사를 찾을 수 없다: " + mealId));
        if (meal.shouldSkip()) {
            return new Skip(null);
        }
        return new AnalyzeMealContext(mealId, task.payload());
    }

    /** 사진 URL 은 여기서(호출 직전에) 새로 만든다 — 큐에 넣을 때 만든 URL 은 적체 · 재시도 뒤면 만료됐을 수 있다. */
    @Override
    public Analysis callAi(AnalyzeMealContext ctx, AiClient ai) {
        return ResponseParser.parse(ai.analyzeMeal(request(ctx.payload())));
    }

    @Override
    public Map<String, Object> apply(ClaimedTask task, AnalyzeMealContext ctx, Analysis analysis) {
        Optional<MealForAnalysis> meal = meals.lock(ctx.mealId());
        if (meal.isEmpty() || meal.get().shouldSkip()) {
            return null;
        }
        if (analysis.items().isEmpty()) {
            return finish(ctx.mealId(), MealStatus.FAILED, 0);
        }
        try {
            // 후보 확인 · 이름 매칭도 SAVEPOINT 안에서 한다 (Python _link 가 begin_nested 안)
            meals.replaceModelItems(ctx.mealId(), () -> toNewItems(analysis.items()));
        } catch (DataAccessException e) {
            return failOrThrow(task, ctx.mealId(), e);
        }
        // 커밋하지 않는다. 큐가 DONE 과 함께 한 번에 커밋한다
        log.info("분석 완료 mealId={} items={} safetyStatus={}",
                ctx.mealId(), analysis.items().size(), analysis.safetyStatus());
        return finish(ctx.mealId(), MealStatus.REVIEW_REQUIRED, analysis.items().size());
    }

    /** 그사이 지워졌거나 분석 중이 아니게 된 식사는 건드리지 않는다. */
    @Override
    public Map<String, Object> onAiError(ClaimedTask task, AnalyzeMealContext ctx, RuntimeException exc) {
        Optional<MealForAnalysis> meal = meals.lock(ctx.mealId());
        if (meal.isEmpty() || meal.get().shouldSkip()) {
            return null;
        }
        return failOrThrow(task, ctx.mealId(), exc);
    }

    /**
     * 마지막 시도 전이면 다시 던져 큐의 재시도에 맡기고, 마지막이면 FAILED 로 끝낸다. 재시도해도 같은 실패
     * ({@link NonRetryableException}, 예: AI 4xx)는 마지막 시도로 본다 — 던지면 큐가 바로 격리하는데 식사는 ANALYZING 에 남는다.
     */
    private Map<String, Object> failOrThrow(ClaimedTask task, UUID mealId, RuntimeException exc) {
        if (!isLastAttempt(task) && !(exc instanceof NonRetryableException)) {
            throw exc;
        }
        // 예외 메시지에 AI 응답 일부 · SQL 값이 섞일 수 있어 타입만 남긴다
        log.warn("분석 최종 실패 mealId={} attempts={} error={}",
                mealId, task.attempts() + 1, exc.getClass().getSimpleName());
        return finish(mealId, MealStatus.FAILED, 0);
    }

    /** Python {@code _is_last_attempt} — task.attempts 는 이번 claim 이전 값이다. 큐의 격리 판정과 같은 식. */
    private boolean isLastAttempt(ClaimedTask task) {
        return task.attempts() + 1 >= queue.maxAttempts();
    }

    /**
     * 후보 id 가 food_refs 에 실재하면 그대로, 아니면 음식명으로 찾은 1위 후보(없으면 null). 걸렸으면 화면 이름은 그 공공 DB
     * 음식명이고 AI 이름은 original_food_name 에만 남는다 — 보이는 이름과 계산된 칼로리가 다른 음식을 가리키지 않게 한다.
     */
    private List<NewModelItem> toNewItems(List<Recognized> items) {
        Set<String> candidates = items.stream().map(Recognized::foodRefId).filter(Objects::nonNull).collect(toSet());
        Set<String> known = meals.existingFoodRefIds(candidates);
        List<String> links = new ArrayList<>(items.size());
        for (Recognized item : items) {
            links.add(item.foodRefId() != null && known.contains(item.foodRefId())
                    ? item.foodRefId()
                    : nutrition.resolveByName(item.name()).orElse(null));
        }
        Map<String, String> names = meals.foodRefNames(links.stream().filter(Objects::nonNull).collect(toSet()));
        List<NewModelItem> out = new ArrayList<>(items.size());
        for (int n = 0; n < items.size(); n++) {
            Recognized item = items.get(n);
            String link = links.get(n);
            out.add(new NewModelItem(item.name(), link != null ? names.getOrDefault(link, item.name()) : item.name(),
                    item.amount(), item.unit(), Grams.toGrams(item.amount(), item.unit()), item.confidence(), link,
                    RAW_JSON.writeValueAsString(item.raw())));
        }
        return out;
    }

    /** {@code AnalyzeMealRequest}. 필수 키가 빠진 payload 는 Python 처럼(KeyError) 던진다 — AI 실패로 다뤄진다. */
    private Map<String, Object> request(Map<String, Object> body) {
        Object imageKey = body.get("imageKey");
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("mealId", required(body, "mealId"));
        req.put("mealType", required(body, "mealType"));
        req.put("eatenAt", required(body, "eatenAt"));
        req.put("stage", required(body, "stage"));
        // Python `if image_key` — 빈 문자열도 None
        req.put("imageUrl", imageKey instanceof String k && !k.isEmpty() ? storage.url(k) : null);
        req.put("rawText", body.get("rawText"));
        return req;
    }

    private static Object required(Map<String, Object> body, String key) {
        if (!body.containsKey(key)) {
            throw new IllegalArgumentException("payload 에 " + key + " 가 없다");
        }
        return body.get(key);
    }

    /** task_queue.result 에는 식별자 · 상태 · 개수만 — 음식명은 남기지 않는다. */
    private Map<String, Object> finish(UUID mealId, MealStatus status, int count) {
        meals.setStatus(mealId, status);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("mealId", mealId.toString());
        r.put("status", status.name());
        r.put("itemCount", count);
        return r;
    }
}
