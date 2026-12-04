package com.dundunjigi.be.service.chat;

import com.dundunjigi.be.core.text.PythonStrings;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.chat.ChatMessageRole;
import com.dundunjigi.be.domain.chat.ChatMessageStatus;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.feedback.StoredSuggestion;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.repository.ChatRepository;
import com.dundunjigi.be.repository.ChatRepository.Conversation;
import com.dundunjigi.be.repository.ChatRepository.StoredMessage;
import com.dundunjigi.be.repository.ChatRepository.WorkerReply;
import com.dundunjigi.be.repository.EvaluationRepository;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.repository.LongTermFeedbackRepository;
import com.dundunjigi.be.repository.MealFeedbackRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code chat.reply} 의 DB 단계. 정본 backend/app/worker/jobs/chat_reply.py. 트랜잭션은 큐가 연다.
 * 로그 · 반환값에는 식별자와 개수만 — 질문 · 답 · 음식명 · 약제를 남기지 않는다.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ChatReplyWorkerService {

    /** AI 에 싣는 지난 대화 상한. 오래된 것부터 버린다. */
    private static final int HISTORY_LIMIT = 20;
    /** {@code chat_food_cards.food_name} 컬럼 길이(코드 포인트). 넘는 이름의 카드는 자르지 않고 버린다. */
    private static final int FOOD_NAME_MAX = 255;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Logger log = LoggerFactory.getLogger(ChatReplyWorkerService.class);

    private final ChatRepository chats;
    private final MealRepository meals;
    private final MealFeedbackRepository feedback;
    private final EvaluationRepository evaluations;
    private final MedicationRecordRepository medications;
    private final LongTermFeedbackRepository longTerm;
    private final FoodRefSearchRepository foods;
    private final Clock clock;

    public ChatReplyWorkerService(ChatRepository chats, MealRepository meals, MealFeedbackRepository feedback,
                                  EvaluationRepository evaluations, MedicationRecordRepository medications,
                                  LongTermFeedbackRepository longTerm, FoodRefSearchRepository foods, Clock clock) {
        this.chats = chats;
        this.meals = meals;
        this.feedback = feedback;
        this.evaluations = evaluations;
        this.medications = medications;
        this.longTerm = longTerm;
        this.foods = foods;
        this.clock = clock;
    }

    /** {@code skip} 이면 할 일이 없다. {@code failReason} 이 있으면 AI 를 부르지 않고 FAILED 로 끝낸다. */
    public record Context(UUID messageId, boolean skip, String failReason, Map<String, Object> request) {}

    /** @param attempts 이번 시도 이전까지 집힌 횟수 */
    public Context load(UUID messageId, int attempts) {
        WorkerReply reply = chats.findReplyForWorker(messageId).orElse(null);
        if (reply == null || reply.status() != ChatMessageStatus.GENERATING) {
            log.info("챗봇 답변 건너뜀 messageId={} reason=NOT_GENERATING", messageId);
            return new Context(messageId, true, null, null);
        }
        if (reply.stale()) {
            return failing(messageId, "EXPIRED");
        }
        // 앞선 시도가 AI 를 부른 뒤 터졌거나 워커가 죽었다 — 큐의 재시도가 AI 재시도로 새지 않게 한다.
        if (attempts > 0) {
            return failing(messageId, "RETRIED");
        }

        Conversation conversation = chats.findForWorker(reply.conversationId()).orElse(null);
        List<StoredMessage> messages = chats.messages(reply.conversationId());
        int question = position(messages, messageId) - 1;
        while (question >= 0 && messages.get(question).role() != ChatMessageRole.USER) {
            question--;
        }
        if (conversation == null || question < 0 || !hasText(messages.get(question))) {
            return failing(messageId, "NO_QUESTION");
        }

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("userId", conversation.userId().toString());
        request.put("conversationId", conversation.id().toString());
        request.put("text", messages.get(question).text());
        request.put("history", history(messages.subList(0, question)));
        request.put("context", context(conversation));
        return new Context(messageId, false, null, request);
    }

    /** 답변을 잠그고 다시 본 뒤 READY 또는 FAILED 로 쓴다. */
    public Map<String, Object> apply(Context ctx, Map<String, Object> result) {
        // AI 를 기다리는 동안 잠그지 않았다 — 그사이 A-2 의 만료 처리가 FAILED 를 썼으면 되살리지 않는다.
        if (!lockGenerating(ctx.messageId())) {
            return stale();
        }
        if (ctx.failReason() != null) {
            return fail(ctx.messageId(), ctx.failReason());
        }
        SafetyStatus safety = result == null ? null : safety(result.get("safetyStatus"));
        if (safety == null) {
            return fail(ctx.messageId(), "BAD_RESPONSE");
        }
        if (safety != SafetyStatus.SAFE) {
            // 챗봇에는 검수 흐름이 없다 — REVIEW_REQUIRED 도 노출하지 않는다. 문장 · 카드는 버린다.
            chats.completeMessage(ctx.messageId(), null, SafetyStatus.BLOCKED);
            return ready(ctx.messageId(), SafetyStatus.BLOCKED, 0);
        }
        if (!(result.get("text") instanceof String text) || isBlank(text)) {
            return fail(ctx.messageId(), "EMPTY_TEXT");
        }

        List<StoredSuggestion> cards = StoredSuggestion.parseAll(JSON.valueToTree(result.get("foodCards"))).stream()
                .filter(card -> !isBlank(card.foodName()) && !isBlank(card.advice())
                        && card.foodName().codePointCount(0, card.foodName().length()) <= FOOD_NAME_MAX)
                .toList();
        requireEncodable(text);
        cards.forEach(card -> {
            requireEncodable(card.foodName());
            requireEncodable(card.advice());
            requireEncodable(card.foodRefId());
        });
        // 공공 DB 에 없는 id 는 "이 음식" 이라는 거짓 링크라 버린다.
        Set<String> known = foods.existingIds(cards.stream().map(StoredSuggestion::foodRefId)
                .filter(id -> id != null).collect(Collectors.toSet()));

        chats.completeMessage(ctx.messageId(), text, SafetyStatus.SAFE);
        for (int position = 0; position < cards.size(); position++) {
            StoredSuggestion card = cards.get(position);
            chats.addFoodCard(ctx.messageId(), position, card.foodName(), card.advice(),
                    card.foodRefId() != null && known.contains(card.foodRefId()) ? card.foodRefId() : null);
        }
        return ready(ctx.messageId(), SafetyStatus.SAFE, cards.size());
    }

    /** AI 호출이 실패했다. 재시도하지 않고 FAILED 로 둔다 — FE 는 30초만 기다린다. */
    public Map<String, Object> aiFailed(Context ctx, String reason) {
        return lockGenerating(ctx.messageId()) ? fail(ctx.messageId(), reason) : stale();
    }

    private boolean lockGenerating(UUID messageId) {
        boolean generating = chats.lockReplyForWorker(messageId)
                .filter(status -> status == ChatMessageStatus.GENERATING).isPresent();
        if (!generating) {
            log.info("챗봇 답변 건너뜀 messageId={} reason=STALE", messageId);
        }
        return generating;
    }

    private static Map<String, Object> stale() {
        return Map.of("skipped", "STALE");
    }

    private Map<String, Object> fail(UUID messageId, String reason) {
        chats.failMessage(messageId);
        log.warn("챗봇 답변 실패 messageId={} reason={}", messageId, reason);
        return Map.of("messageId", messageId.toString(), "status", "FAILED", "reason", reason);
    }

    private static Map<String, Object> ready(UUID messageId, SafetyStatus safety, int cards) {
        log.info("챗봇 답변 완료 messageId={} safetyStatus={} cards={}", messageId, safety, cards);
        return Map.of("messageId", messageId.toString(), "status", "READY", "safetyStatus", safety.name(),
                "cardCount", cards);
    }

    private static Context failing(UUID messageId, String reason) {
        return new Context(messageId, false, reason, null);
    }

    private static SafetyStatus safety(Object raw) {
        try {
            return SafetyStatus.fromAi(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return PythonStrings.strip(value).isEmpty();
    }

    /**
     * 짝 없는 서로게이트는 UTF-8 로 쓸 수 없다. JDBC 는 조용히 {@code ?} 로 바꿔 넣으므로 Python 처럼 실패시킨다
     * (큐가 다시 집으면 {@code RETRIED} 로 닫힌다). 메시지에 값을 넣지 않는다.
     */
    private static void requireEncodable(String value) {
        if (value != null && value.codePoints().anyMatch(cp -> cp >= 0xD800 && cp <= 0xDFFF)) {
            throw new IllegalArgumentException("AI response is not valid UTF-8");
        }
    }

    private static int position(List<StoredMessage> messages, UUID messageId) {
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i).id().equals(messageId)) {
                return i;
            }
        }
        throw new IllegalStateException("Reply is missing from its conversation " + messageId);
    }

    private static boolean hasText(StoredMessage message) {
        return message.text() != null && !message.text().isEmpty();
    }

    /**
     * ASSISTANT 는 READY · SAFE · 본문 있음만. USER 는 바로 다음 답이 BLOCKED 면 뺀다 — 가드레일이 막은 질문을 다시
     * 실으면 AI 가 뒤늦게 답할 수 있다.
     */
    private static List<Map<String, Object>> history(List<StoredMessage> prior) {
        List<Map<String, Object>> turns = new ArrayList<>();
        for (int i = 0; i < prior.size(); i++) {
            StoredMessage message = prior.get(i);
            boolean included = message.role() == ChatMessageRole.USER
                    ? i + 1 >= prior.size() || prior.get(i + 1).safetyStatus() != SafetyStatus.BLOCKED
                    : message.status() == ChatMessageStatus.READY && message.safetyStatus() == SafetyStatus.SAFE;
            if (included && hasText(message)) {
                turns.add(Map.of("role", message.role().name(), "text", message.text()));
            }
        }
        return turns.subList(Math.max(0, turns.size() - HISTORY_LIMIT), turns.size()).stream().toList();
    }

    private Map<String, Object> context(Conversation conversation) {
        UUID userId = conversation.userId();
        var medication = medications.findByUserIdAndEffectiveToIsNull(userId).orElse(null);
        LocalDate today = clock.instant().atZone(PythonTime.KST).toLocalDate();

        Map<String, Object> current = null;
        if (medication != null) {
            current = new LinkedHashMap<>();
            current.put("drugName", medication.getDrugName());
            current.put("doseMg", medication.getDoseMg().doubleValue());
        }
        Map<String, Object> day = new LinkedHashMap<>();
        day.put("date", today.toString());
        day.put("meals", chats.evaluatedMeals(userId,
                        today.atStartOfDay(PythonTime.KST).toOffsetDateTime(),
                        today.plusDays(1).atStartOfDay(PythonTime.KST).toOffsetDateTime())
                .stream().map(meal -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("mealType", meal.type().name());
                    out.put("skipped", meal.skipped());
                    out.put("foods", chats.foodNames(meal.id()));
                    out.put("qqs", qqs(meal.id()));
                    return out;
                }).toList());

        Map<String, Object> out = new LinkedHashMap<>();
        // 저장된 단계를 그대로 싣는다 — 오늘 기준 재판정을 하지 않는다.
        out.put("stage", (medication == null ? MedicationStage.PRE_DOSE : medication.getStage()).name());
        out.put("medication", current);
        out.put("today", day);
        out.put("baseMeal", baseMeal(conversation));
        out.put("longTerm", longTerm.latestSafe(userId).map(row -> {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("periodType", row.periodType().name());
            summary.put("trendSummary", row.trendSummary());
            summary.put("recommendation", row.recommendation());
            return summary;
        }).orElse(null));
        return out;
    }

    /** 기준 끼니. {@code meal_id} 는 soft delete 를 모르므로 본인의 살아있는 끼니로만 읽는다. */
    private Map<String, Object> baseMeal(Conversation conversation) {
        if (conversation.mealId() == null) {
            return null;
        }
        Meal meal = meals.findOwned(conversation.userId(), conversation.mealId()).orElse(null);
        if (meal == null) {
            return null;
        }
        // 확정 전 끼니의 추천은 고치기 전 끼니를 보고 쓴 것이다.
        List<StoredSuggestion> suggestions = meal.getStatus() == MealStatus.EVALUATED
                ? feedback.showableSuggestions(meal.getId()) : List.of();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mealId", meal.getId().toString());
        out.put("mealType", meal.getMealType().name());
        out.put("skipped", meal.isSkipped());
        out.put("qqs", qqs(meal.getId()));
        out.put("suggestions", suggestions.stream()
                .map(s -> Map.of("foodName", s.foodName(), "advice", s.advice())).toList());
        return out;
    }

    /** 평가 행이 없으면 null. 못 잰 축은 null 로 남긴다 — 0 으로 채우지 않는다. */
    private Map<String, Object> qqs(UUID mealId) {
        return evaluations.findByMeal(mealId).map(e -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("quantity", number(e.quantityScore()));
            out.put("quality", number(e.qualityScore()));
            out.put("satiety", number(e.satietyScore()));
            return out;
        }).orElse(null);
    }

    private static Double number(BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }
}
