package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.chat.ChatMessageRole;
import com.dundunjigi.be.domain.chat.ChatMessageStatus;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 챗봇 대화 · 메시지 · 카드. 정본 backend/app/crud/chat.py. 잠금은 Python 과 같은 {@code FOR NO KEY UPDATE} 다 —
 * {@code FOR UPDATE} 면 다른 트랜잭션의 FK 검사(KEY SHARE)를 막아 {@code feedback.meal} 워커와 교착한다.
 */
@Repository
public class ChatRepository {

    /** 만료된 {@code GENERATING} 답의 나이(초). {@code crud/chat.py::CHAT_REPLY_STALE_SEC}. */
    static final int REPLY_STALE_SEC = 120;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public ChatRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    /** 같은 사용자의 "새 대화" 를 줄 세운다. 사용자 행이 없으면 false. */
    public boolean lockUser(UUID userId) {
        return !jdbc.queryForList("select id from users where id = ? for no key update", UUID.class, userId).isEmpty();
    }

    public Optional<MealRef> findOwnedMeal(UUID userId, UUID mealId) {
        return jdbc.query("select id, status::text as status from meals"
                        + " where id = ? and user_id = ? and deleted_at is null",
                (rs, n) -> new MealRef(rs.getObject("id", UUID.class), "EVALUATED".equals(rs.getString("status"))),
                mealId, userId).stream().findFirst();
    }

    public Optional<UUID> latestEvaluatedMealId(UUID userId) {
        return jdbc.queryForList("""
                select id from meals where user_id = ? and deleted_at is null and status = 'EVALUATED'
                order by eaten_at desc, created_at desc limit 1""", UUID.class, userId).stream().findFirst();
    }

    public void closeOpenConversation(UUID userId) {
        jdbc.update("update chat_conversations set closed_at = now() where user_id = ? and closed_at is null", userId);
    }

    public UUID createConversation(UUID userId, UUID mealId) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into chat_conversations (id, user_id, meal_id) values (?, ?, ?)", id, userId, mealId);
        return id;
    }

    /** {@code created_at} 은 DB 의 {@code clock_timestamp()} 기본값 — 넣은 순서가 정렬 순서다. */
    public StoredMessage addMessage(UUID conversationId, ChatMessageRole role, ChatMessageStatus status, String text,
            SafetyStatus safety) {
        UUID id = UUID.randomUUID();
        OffsetDateTime createdAt = jdbc.queryForObject("""
                insert into chat_messages (id, conversation_id, role, status, text, safety_status)
                values (?, ?, ?::chat_message_role, ?::chat_message_status, ?, ?::safety_status)
                returning created_at""", OffsetDateTime.class,
                id, conversationId, role.name(), status.name(), text, safety == null ? null : safety.name());
        return new StoredMessage(id, role, status, text, safety, createdAt);
    }

    public StoredCard addFoodCard(UUID messageId, int position, String foodName, String advice, String foodRefId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into chat_food_cards (id, message_id, position, food_name, advice, food_ref_id)
                values (?, ?, ?, ?, ?, ?)""", id, messageId, position, foodName, advice, foodRefId);
        return new StoredCard(id, messageId, foodName, foodRefId);
    }

    /** 본인의 대화. 닫힌 것도 돌려준다. */
    public Optional<Conversation> findOwned(UUID userId, UUID conversationId) {
        return jdbc.query("select id, user_id, meal_id from chat_conversations where id = ? and user_id = ?",
                ChatRepository::conversation, conversationId, userId).stream().findFirst();
    }

    public Optional<Conversation> findOpen(UUID userId) {
        return jdbc.query("select id, user_id, meal_id from chat_conversations where user_id = ? and closed_at is null",
                ChatRepository::conversation, userId).stream().findFirst();
    }

    public List<StoredMessage> messages(UUID conversationId) {
        return jdbc.query("""
                select id, role::text as role, status::text as status, text, safety_status::text as safety_status,
                       created_at
                from chat_messages where conversation_id = ? order by created_at, id""",
                ChatRepository::message, conversationId);
    }

    /** 여러 메시지의 카드를 한 번에, 메시지별 {@code position} 순. */
    public List<StoredCard> cards(List<UUID> messageIds) {
        if (messageIds.isEmpty()) {
            return List.of();
        }
        return named.query("""
                select id, message_id, food_name, food_ref_id from chat_food_cards
                where message_id in (:ids) order by message_id, position""", Map.of("ids", messageIds),
                (rs, n) -> new StoredCard(rs.getObject("id", UUID.class), rs.getObject("message_id", UUID.class),
                        rs.getString("food_name"), rs.getString("food_ref_id")));
    }

    /** 본인의 열린 대화를 잠근다. 닫히는 중이면 커밋을 기다렸다가 false. */
    public boolean lockOpenConversation(UUID userId, UUID conversationId) {
        return !jdbc.queryForList("select id from chat_conversations"
                + " where id = ? and user_id = ? and closed_at is null for no key update",
                UUID.class, conversationId, userId).isEmpty();
    }

    /** 생성 중인 답변을 잠근다 — 잠그지 않으면 만료 처리가 그 사이 커밋된 READY 를 덮어쓴다. */
    public Optional<PendingReply> lockGeneratingReply(UUID conversationId) {
        return jdbc.query("""
                select id, created_at < clock_timestamp() - make_interval(secs => ?) as stale
                from chat_messages
                where conversation_id = ? and role = 'ASSISTANT' and status = 'GENERATING'
                order by created_at desc limit 1 for no key update""",
                (rs, n) -> new PendingReply(rs.getObject("id", UUID.class), rs.getBoolean("stale")),
                REPLY_STALE_SEC, conversationId).stream().findFirst();
    }

    public void failMessage(UUID messageId) {
        jdbc.update("update chat_messages set status = 'FAILED', text = null, safety_status = null where id = ?",
                messageId);
    }

    private static Conversation conversation(ResultSet rs, int n) throws SQLException {
        return new Conversation(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("meal_id", UUID.class));
    }

    private static StoredMessage message(ResultSet rs, int n) throws SQLException {
        String safety = rs.getString("safety_status");
        return new StoredMessage(rs.getObject("id", UUID.class), ChatMessageRole.valueOf(rs.getString("role")),
                ChatMessageStatus.valueOf(rs.getString("status")), rs.getString("text"),
                safety == null ? null : SafetyStatus.valueOf(safety),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    public record PendingReply(UUID id, boolean stale) {}

    public record MealRef(UUID id, boolean evaluated) {}

    public record Conversation(UUID id, UUID userId, UUID mealId) {}

    public record StoredMessage(UUID id, ChatMessageRole role, ChatMessageStatus status, String text,
            SafetyStatus safetyStatus, OffsetDateTime createdAt) {}

    public record StoredCard(UUID id, UUID messageId, String foodName, String foodRefId) {}
}
