package com.dundunjigi.be.service.chat;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.chat.ChatMessageRole;
import com.dundunjigi.be.domain.chat.ChatMessageStatus;
import com.dundunjigi.be.domain.chat.ChatReplyTask;
import com.dundunjigi.be.domain.feedback.FeedbackSuggestion.Nutrient;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.feedback.StoredSuggestion;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.repository.ChatRepository;
import com.dundunjigi.be.repository.ChatRepository.Conversation;
import com.dundunjigi.be.repository.ChatRepository.StoredCard;
import com.dundunjigi.be.repository.ChatRepository.StoredMessage;
import com.dundunjigi.be.repository.MealFeedbackRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.TaskEnqueueRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 챗봇(AI 코치) 대화. 정본 backend/app/services/chat.py. */
@Service
public class ChatService {

    /** 새 대화의 첫 AI 메시지 — AI 가 쓴 문장이 아니라 BE 고정 문구다. */
    static final String INTRO_TEXT = "다음 끼니로 이 음식은 어떤가요?";

    static final int POLL_INTERVAL_MS = 1000;
    static final int TIMEOUT_MS = 30000;

    private final ChatRepository chats;
    private final MealRepository meals;
    private final MealFeedbackRepository feedback;
    private final TaskEnqueueRepository tasks;

    public ChatService(ChatRepository chats, MealRepository meals, MealFeedbackRepository feedback,
            TaskEnqueueRepository tasks) {
        this.chats = chats;
        this.meals = meals;
        this.feedback = feedback;
        this.tasks = tasks;
    }

    /** 열린 대화를 닫고 새 대화를 연다. */
    @Transactional
    public ConversationView start(UUID userId, UUID mealId) {
        if (!chats.lockUser(userId)) {
            throw new ChatException(ChatException.Reason.USER_NOT_FOUND, "user " + userId + " 를 찾을 수 없습니다.");
        }
        UUID baseMealId;
        boolean evaluated;
        if (mealId != null) {
            Meal meal = meals.findOwned(userId, mealId).orElseThrow(() -> new ChatException(
                    ChatException.Reason.NOT_FOUND, "meal " + mealId + " 를 찾을 수 없습니다."));
            baseMealId = meal.getId();
            evaluated = meal.getStatus() == MealStatus.EVALUATED;
        } else {
            baseMealId = chats.latestEvaluatedMealId(userId).orElse(null);
            evaluated = baseMealId != null;
        }
        List<StoredSuggestion> suggestions = evaluated ? showableSuggestions(baseMealId) : List.of();

        chats.closeOpenConversation(userId);
        UUID conversationId = chats.createConversation(userId, baseMealId);
        if (suggestions.isEmpty()) {
            return new ConversationView(conversationId, baseMealId, List.of());
        }
        // 고정 문구 + 이미 SAFE 판정을 받은 제안의 복사본이라 새로 검사할 문장이 없다.
        StoredMessage intro = chats.addMessage(conversationId, ChatMessageRole.ASSISTANT, ChatMessageStatus.READY,
                INTRO_TEXT, SafetyStatus.SAFE);
        List<StoredCard> cards = new ArrayList<>();
        for (int position = 0; position < suggestions.size(); position++) {
            StoredSuggestion s = suggestions.get(position);
            cards.add(chats.addFoodCard(intro.id(), position, s.foodName(), s.advice(), s.foodRefId()));
        }
        return new ConversationView(conversationId, baseMealId, List.of(view(intro, cardViews(cards))));
    }

    /**
     * 질문을 접수하고 답변 생성을 큐에 넣는다. 컨텍스트는 여기서 모으지 않는다 — 큐 payload 에 건강정보를 남기지 않고
     * 워커가 AI 를 부르기 직전에 읽는다.
     */
    @Transactional
    public SendMessageView send(UUID userId, UUID conversationId, String text) {
        if (!chats.lockOpenConversation(userId, conversationId)) {
            throw conversationNotFound(conversationId);
        }
        chats.lockGeneratingReply(conversationId).ifPresent(pending -> {
            if (!pending.stale()) {
                throw new ChatException(ChatException.Reason.REPLY_IN_PROGRESS, "이전 답변을 아직 만들고 있습니다.");
            }
            chats.failMessage(pending.id());
        });
        StoredMessage question = chats.addMessage(conversationId, ChatMessageRole.USER, ChatMessageStatus.READY,
                text, null);
        StoredMessage reply = chats.addMessage(conversationId, ChatMessageRole.ASSISTANT,
                ChatMessageStatus.GENERATING, null, null);
        tasks.enqueue(ChatReplyTask.TYPE, Map.of("messageId", reply.id().toString()));
        return new SendMessageView(view(question, List.of()), reply.id(), POLL_INTERVAL_MS, TIMEOUT_MS);
    }

    /** 닫힌 대화도 보여 준다. */
    @Transactional(readOnly = true)
    public ConversationView get(UUID userId, UUID conversationId) {
        return conversationView(chats.findOwned(userId, conversationId)
                .orElseThrow(() -> conversationNotFound(conversationId)));
    }

    /** 열린 대화. 없으면 null. */
    @Transactional(readOnly = true)
    public ConversationView latest(UUID userId) {
        return chats.findOpen(userId).map(this::conversationView).orElse(null);
    }

    private static ChatException conversationNotFound(UUID conversationId) {
        return new ChatException(ChatException.Reason.NOT_FOUND,
                "conversation " + conversationId + " 를 찾을 수 없습니다.");
    }

    /** 끼니 피드백 화면이 내용을 싣는 조건과 같다 — SAFE 이고 본문이 있을 때만. */
    private List<StoredSuggestion> showableSuggestions(UUID mealId) {
        return feedback.findByMeal(mealId)
                .filter(row -> row.safetyStatus() == SafetyStatus.SAFE && row.hasText())
                .map(row -> StoredSuggestion.parseAll(row.suggestions()))
                .orElse(List.of());
    }

    private ConversationView conversationView(Conversation conversation) {
        UUID mealId = conversation.mealId() == null ? null
                : meals.findOwned(conversation.userId(), conversation.mealId()).map(Meal::getId).orElse(null);
        List<StoredMessage> messages = chats.messages(conversation.id());
        List<StoredCard> cards = chats.cards(messages.stream().map(StoredMessage::id).toList());
        List<FoodCardView> views = cardViews(cards);
        Map<UUID, List<FoodCardView>> byMessage = new HashMap<>();
        for (int i = 0; i < cards.size(); i++) {
            byMessage.computeIfAbsent(cards.get(i).messageId(), key -> new ArrayList<>()).add(views.get(i));
        }
        return new ConversationView(conversation.id(), mealId, messages.stream()
                .map(m -> readable(m, byMessage.getOrDefault(m.id(), List.of()))).toList());
    }

    /** 넣은 순서를 지킨다. {@code food_refs} 는 한 번만 읽는다. */
    private List<FoodCardView> cardViews(List<StoredCard> cards) {
        Set<String> ids = cards.stream().map(StoredCard::foodRefId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, List<Nutrient>> nutrients = feedback.nutrientsByFoodRef(ids);
        return cards.stream().map(card -> new FoodCardView(card.id(), card.foodName(),
                card.foodRefId() == null ? List.of() : nutrients.getOrDefault(card.foodRefId(), List.of()))).toList();
    }

    /** SAFE 가 아닌 AI 답은 저장된 문장 · 카드가 있어도 비워 내보낸다. */
    private static ChatMessageView readable(StoredMessage message, List<FoodCardView> cards) {
        if (message.role() == ChatMessageRole.ASSISTANT && message.safetyStatus() != SafetyStatus.SAFE) {
            return new ChatMessageView(message.id(), message.role(), message.status(), null, List.of(),
                    message.safetyStatus(), PythonTime.kstIso(message.createdAt()));
        }
        return view(message, cards);
    }

    private static ChatMessageView view(StoredMessage message, List<FoodCardView> cards) {
        return new ChatMessageView(message.id(), message.role(), message.status(), message.text(), cards,
                message.safetyStatus(), PythonTime.kstIso(message.createdAt()));
    }
}
