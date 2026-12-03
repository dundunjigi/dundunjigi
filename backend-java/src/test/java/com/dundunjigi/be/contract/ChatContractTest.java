package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 채팅 API. 정본 backend/app/api/v1/endpoints/chat.py. */
class ChatContractTest extends MealContractBase {

    private static final String CHATS = "/api/v1/chat/conversations";
    private static final String CHAT = CHATS + "/{chat}";
    private static final String LATEST = CHATS + "/latest";
    private static final String MESSAGES = CHAT + "/messages";

    @Test
    void start_without_meals_opens_empty_conversation_and_closes_previous() {
        Vars v = user();
        Exchange first = start(v, "chat", null);
        assertThat(first.java().status()).isEqualTo(201);
        assertThat(first.java().body().at("/data/mealId").isNull()).isTrue();
        assertThat(first.java().body().at("/data/messages").size()).isZero();
        start(v, "chat2", "{}");
        sameChatRows(v);
    }

    @Test
    void start_body_variants() {
        Vars v = user();
        for (String body : new String[] {null, "", "null", "{}", "{\"mealId\":null}", "{\"meal_id\":null}",
                "{\"mealID\":null}", "{\"mealId\":null,\"meal_id\":null}", "{\"mealId\":1}", "{\"mealId\":\"x\"}",
                "[]", "\"a\"", "{\"x\":NaN}", "{", "   "}) {
            both("POST", CHATS, json("user"), body, v);
            for (String type : new String[] {"text/plain", "application/merge-patch+json"}) {
                both("POST", CHATS, Map.of("Content-Type", type, "X-User-Id", "{user}"), body, v);
            }
            both("POST", CHATS, as("user"), body, v);
        }
        sameChatRows(v);
    }

    @Test
    void start_checks_json_then_auth_then_body_then_user() {
        Map<String, String> anonymous = Map.of("Content-Type", "application/json");
        both("POST", CHATS, anonymous, "{");
        both("POST", CHATS, anonymous, "{\"mealID\":1}");
        both("POST", CHATS, anonymous, null);
        both("POST", CHATS, Map.of("X-User-Id", GHOST), null);
        both("POST", CHATS, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"mealID\":1}");
        both("POST", CHATS, Map.of("Content-Type", "application/json", "X-User-Id", GHOST),
                "{\"mealId\":\"" + GHOST + "\"}");
    }

    @Test
    void start_rejects_missing_deleted_and_other_users_meal() {
        Vars v = skippedMeal(user(), "meal", "12:30");
        Vars other = skippedMeal(user(), "other", "12:30");
        v.put("other", other.python.get("other"), other.java.get("other"));
        start(v, null, "{\"mealId\":\"" + GHOST + "\"}");
        start(v, null, "{\"mealId\":\"{other}\"}");
        sql(v, "meal", "update meals set deleted_at = now() where id = ?");
        start(v, null, "{\"mealId\":\"{meal}\"}");
        sameChatRows(v);
    }

    @Test
    void start_uses_latest_confirmed_meal_and_copies_safe_suggestions() {
        Vars v = skippedMeal(user(), "old", "08:00");
        skippedMeal(v, "meal", "12:30");
        meal(v, "draft"); // 확정 전 — 기준이 되지 않는다
        seedFeedback(v, "meal", "SAFE", "body", """
                [{"foodName":"soup","advice":"some soup","candidateFoodRefId":"MCT_SOUP"},
                 "malformed",
                 {"foodName":"fruit","advice":"some fruit","candidateFoodRefId":"missing"},
                 {"foodName":"plain","advice":"plain advice"}]""");
        Exchange started = start(v, "chat", null);
        assertThat(started.java().body().at("/data/mealId").asString()).isEqualTo(v.java.get("meal"));
        assertThat(started.java().body().at("/data/messages/0/foodCards").size()).isEqualTo(3);
        assertThat(started.java().body().at("/data/messages/0/foodCards/0/effects/0/amount").asDouble()).isEqualTo(75);
        get(v, CHAT);
        get(v, LATEST);
        sameChatRows(v);
    }

    @Test
    void start_has_no_intro_when_feedback_is_not_showable_or_meal_unconfirmed() {
        Vars v = skippedMeal(user(), "meal", "12:30");
        String card = "[{\"foodName\":\"soup\",\"advice\":\"a\"}]";
        for (String[] row : new String[][] {{"BLOCKED", "body"}, {"REVIEW_REQUIRED", "body"}, {"SAFE", " \u3000"},
                {"SAFE", null}}) {
            sql(v, "meal", "delete from meal_feedbacks where meal_id = ?");
            seedFeedback(v, "meal", row[0], row[1], card);
            assertThat(start(v, "chat", "{\"mealId\":\"{meal}\"}").java().body().at("/data/messages").size()).isZero();
        }
        meal(v, "draft");
        seedFeedback(v, "draft", "SAFE", "body", card);
        Exchange draft = start(v, "chat", "{\"mealId\":\"{draft}\"}");
        assertThat(draft.java().body().at("/data/mealId").asString()).isEqualTo(v.java.get("draft"));
        assertThat(draft.java().body().at("/data/messages").size()).isZero();
        sameChatRows(v);
    }

    @Test
    void start_with_oversized_suggestion_name_is_same_failure() {
        Vars v = skippedMeal(user(), "meal", "12:30");
        start(v, "chat", null); // 피드백이 아직 없어 첫 메시지 없이 열린다
        seedFeedback(v, "meal", "SAFE", "body",
                "[{\"foodName\":\"" + "가".repeat(256) + "\",\"advice\":\"a\"}]");
        assertThat(start(v, null, null).java().status()).isEqualTo(500);
        // 실패한 시작은 통째로 되돌아가 앞의 대화가 열린 채 남는다
        Exchange latest = get(v, LATEST);
        assertThat(latest.capture("/data/conversationId"))
                .isEqualTo(new Exchange.Pair(v.python.get("chat"), v.java.get("chat")));
        sameChatRows(v);
    }

    @Test
    void latest_without_conversation_is_null_and_ignores_closed() {
        Vars v = user();
        assertThat(get(v, LATEST).java().body().at("/data").isNull()).isTrue();
        start(v, "chat", null);
        sql(v, "chat", "update chat_conversations set closed_at = now() where id = ?");
        assertThat(get(v, LATEST).java().body().at("/data").isNull()).isTrue();
        get(v, CHAT); // 닫힌 대화도 200
        both("GET", LATEST, Map.of("X-User-Id", GHOST), null);
        both("GET", LATEST, Map.of(), null);
    }

    @Test
    void get_hides_other_users_and_checks_auth_before_path() {
        Vars v = user();
        start(v, "chat", null);
        Vars other = user();
        other.put("chat", v.python.get("chat"), v.java.get("chat"));
        get(other, CHAT);
        get(v, CHATS + "/" + GHOST);
        get(v, CHATS + "/not-a-uuid");
        both("GET", CHATS + "/not-a-uuid", Map.of(), null);
        both("GET", CHATS, as("user"), null, v);
    }

    @Test
    void get_masks_unsafe_replies_orders_cards_and_flags_blocked_last_message() {
        Vars v = skippedMeal(user(), "meal", "12:30");
        start(v, "chat", "{\"mealId\":\"{meal}\"}");
        message(v, "USER", "READY", "질문", null);
        String safe = "safe";
        message(v, "ASSISTANT", "READY", "답", "SAFE");
        card(v, 1, "두번째", "MCT_NOSERV");
        card(v, 0, "첫번째", "MCT_SOUP");
        message(v, "ASSISTANT", "READY", "숨김", "REVIEW_REQUIRED");
        card(v, 0, "숨김", null);
        message(v, "ASSISTANT", "FAILED", null, null);
        message(v, "ASSISTANT", "READY", safe, "BLOCKED");
        Exchange blocked = get(v, CHAT);
        assertThat(blocked.java().body().at("/error/code").asString()).isEqualTo("MEDICAL_QUESTION_DETECTED");
        assertThat(blocked.java().body().at("/data/messages/1/foodCards/0/foodName").asString()).isEqualTo("첫번째");
        assertThat(blocked.java().body().at("/data/messages/2/text").isNull()).isTrue();
        get(v, LATEST);
        message(v, "ASSISTANT", "GENERATING", null, null);
        assertThat(get(v, CHAT).java().body().at("/error").isNull()).isTrue();
        sql(v, "meal", "update meals set deleted_at = now() where id = ?");
        assertThat(get(v, CHAT).java().body().at("/data/mealId").isNull()).isTrue();
    }

    @Test
    void send_accepts_question_and_enqueues_reply_then_conflicts_until_stale() {
        Vars v = user();
        start(v, "chat", null);
        Exchange sent = send(v, "{\"text\":\"  저녁 뭐 먹지  \"}");
        assertThat(sent.java().status()).isEqualTo(202);
        assertThat(sent.java().body().at("/data/userMessage/text").asString()).isEqualTo("저녁 뭐 먹지");
        assertThat(send(v, "{\"text\":\"again\"}").java().status()).isEqualTo(409);
        age(v, 110);
        send(v, "{\"text\":\"again\"}");
        age(v, 130);
        assertThat(send(v, "{\"text\":\"again\"}").java().status()).isEqualTo(202);
        get(v, CHAT);
        sameChatRows(v);
    }

    @Test
    void send_body_variants() {
        Vars v = user();
        start(v, "chat", null);
        for (String body : new String[] {null, "", "null", "{}", "[]", "{\"text\":null}", "{\"text\":1}",
                "{\"text\":true}", "{\"text\":\"\"}", "{\"text\":\" \\u3000\\u0085\"}", "{\"text\":\"\\u001c\"}",
                "{\"message\":\"a\"}", "{\"text\":\"a\",\"extra\":1}", "{\"text\":\"" + "a".repeat(501) + "\"}",
                "{\"text\":\"" + "😀".repeat(501) + "\"}", "{\"text\":\"\\ud800\"}", "{\"text\":\"a\\u0000b\"}",
                "{", "{\"text\":\" " + "😀".repeat(500) + " \"}"}) {
            send(v, body);
            fail(v); // 접수된 것이 있으면 닫아 다음 변형이 409 가 되지 않게 한다
        }
        both("POST", MESSAGES, Map.of("Content-Type", "text/plain", "X-User-Id", "{user}"), "{\"text\":\"a\"}", v);
        both("POST", MESSAGES, as("user"), "{\"text\":\"a\"}", v);
        sameChatRows(v);
    }

    @Test
    void send_checks_order_ownership_and_closed_conversation() {
        Vars v = user();
        start(v, "chat", null);
        Map<String, String> anonymous = Map.of("Content-Type", "application/json");
        both("POST", MESSAGES, anonymous, "{", v);
        both("POST", MESSAGES, anonymous, "{}", v);
        both("POST", CHATS + "/bad/messages", anonymous, "{}", v);
        both("POST", CHATS + "/bad/messages", json("user"), "{}", v);
        both("POST", CHATS + "/bad/messages", json("user"), "{\"text\":\"a\"}", v);
        both("POST", CHATS + "/latest/messages", json("user"), "{\"text\":\"a\"}", v);
        both("POST", CHATS + "/" + GHOST + "/messages", json("user"), "{\"text\":\"a\"}", v);
        Vars other = user();
        other.put("chat", v.python.get("chat"), v.java.get("chat"));
        send(other, "{\"text\":\"a\"}");
        start(v, "newChat", null); // "chat" 은 닫혔다
        send(v, "{\"text\":\"a\"}");
        sameChatRows(v);
    }

    private Exchange send(Vars v, String body) {
        return both("POST", MESSAGES, json("user"), body, v);
    }

    /** 생성 중 답변의 나이를 {@code seconds} 초로 만든다. */
    private void age(Vars v, int seconds) {
        for (var side : List.of(v.python, v.java)) {
            jdbc.update("""
                    update chat_messages set created_at = clock_timestamp() - make_interval(secs => ?)
                    where conversation_id = ?::uuid and status = 'GENERATING'""", seconds, side.get("chat"));
        }
    }

    private void fail(Vars v) {
        for (var side : List.of(v.python, v.java)) {
            jdbc.update("update chat_messages set status = 'FAILED' where conversation_id = ?::uuid"
                    + " and status = 'GENERATING'", side.get("chat"));
        }
    }

    // ── 도구 ─────────────────────────────────────────

    /** {@code name} 이 있으면 conversationId 를 담는다. body 의 {@code {meal}} 은 쪽마다 치환된다. */
    private Exchange start(Vars v, String name, String body) {
        Exchange e = both("POST", CHATS, body == null ? as("user") : json("user"), body, v);
        if (name != null) {
            e.capture(v, name, "/data/conversationId");
        }
        return e;
    }

    private Vars skippedMeal(Vars v, String name, String time) {
        return meal(v, name, "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T" + time
                + ":00+09:00\",\"skipped\":true}");
    }

    private void seedFeedback(Vars v, String meal, String safety, String body, String suggestions) {
        for (var side : List.of(v.python, v.java)) {
            jdbc.update("""
                    insert into meal_feedbacks (id, meal_id, user_id, body, reasoning, suggestions, safety_status)
                    select gen_random_uuid(), id, user_id, ?, 'r', ?::jsonb, ?::safety_status
                    from meals where id = ?::uuid""", body, suggestions, safety, side.get(meal));
        }
    }

    private void message(Vars v, String role, String status, String text, String safety) {
        for (var side : List.of(v.python, v.java)) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    insert into chat_messages (id, conversation_id, role, status, text, safety_status)
                    values (?, ?::uuid, ?::chat_message_role, ?::chat_message_status, ?, ?::safety_status)""",
                    id, side.get("chat"), role, status, text, safety);
            side.put("message", id.toString());
        }
    }

    /** 마지막으로 넣은 메시지에 카드를 단다. */
    private void card(Vars v, int position, String name, String foodRefId) {
        for (var side : List.of(v.python, v.java)) {
            jdbc.update("""
                    insert into chat_food_cards (id, message_id, position, food_name, advice, food_ref_id)
                    values (gen_random_uuid(), ?::uuid, ?, ?, 'a', ?)""", side.get("message"), position, name,
                    foodRefId);
        }
    }

    private List<String> chatRows(String user) {
        List<String> out = new ArrayList<>();
        out.addAll(jdbc.queryForList("""
                select concat_ws('|', 'conversation', (c.meal_id is null), m.eaten_at::text, (c.closed_at is null))
                from chat_conversations c left join meals m on m.id = c.meal_id
                where c.user_id = ?::uuid order by c.created_at""", String.class, user));
        out.addAll(jdbc.queryForList("""
                select concat_ws('|', 'message', m.role::text, m.status::text, coalesce(m.text, '<null>'),
                                 coalesce(m.safety_status::text, '<null>'))
                from chat_messages m join chat_conversations c on c.id = m.conversation_id
                where c.user_id = ?::uuid order by c.created_at, m.created_at""", String.class, user));
        out.addAll(jdbc.queryForList("""
                select concat_ws('|', 'card', f.position, f.food_name, f.advice, coalesce(f.food_ref_id, '<null>'))
                from chat_food_cards f join chat_messages m on m.id = f.message_id
                join chat_conversations c on c.id = m.conversation_id
                where c.user_id = ?::uuid order by m.created_at, f.position""", String.class, user));
        out.addAll(jdbc.queryForList("""
                select concat_ws('|', 'task', t.type, t.status::text, (t.payload - 'messageId')::text, t.attempts,
                                 m.role::text, m.status::text)
                from task_queue t join chat_messages m on m.id::text = t.payload ->> 'messageId'
                join chat_conversations c on c.id = m.conversation_id
                where c.user_id = ?::uuid order by m.created_at""", String.class, user));
        return out;
    }

    private void sameChatRows(Vars v) {
        assertThat(chatRows(v.java.get("user"))).isEqualTo(chatRows(v.python.get("user")));
    }
}
