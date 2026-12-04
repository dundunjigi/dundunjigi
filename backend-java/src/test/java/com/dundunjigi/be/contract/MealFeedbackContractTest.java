package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.recording.Recordings;
import com.dundunjigi.be.support.recording.Recordings.Mode;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MealFeedbackContractTest extends MealContractBase {

    private static final String FEEDBACK = MEALS + "/{meal}/feedback";
    private static final String CHECKINS = MEALS + "/{meal}/satiety-checkins";

    @Test
    void pending_generating_failed_and_retry_follow_latest_task() {
        Vars v = skippedMeal();
        assertThat(get(v, FEEDBACK).java().body().at("/data/feedbackStatus").asString()).isEqualTo("PENDING");
        sql(v, "meal", """
                update task_queue set status = 'PROCESSING'
                where type = 'feedback.meal' and payload ->> 'mealId' = ?::text
                """);
        assertThat(get(v, FEEDBACK).java().body().at("/data/feedbackStatus").asString()).isEqualTo("GENERATING");
        sql(v, "meal", """
                update task_queue set status = 'FAILED'
                where type = 'feedback.meal' and payload ->> 'mealId' = ?::text
                """);
        assertThat(get(v, FEEDBACK).java().body().at("/data/feedbackStatus").asString()).isEqualTo("FAILED");
        both("POST", FEEDBACK + "/retry", as("user"), null, v);
        both("POST", FEEDBACK + "/retry", as("user"), null, v);
        assertThat(get(v, FEEDBACK).java().body().at("/data/feedbackStatus").asString()).isEqualTo("PENDING");
        // 쪽마다 같은 단언 — Python 쪽은 녹화한 값
        for (Integer queued : eachSide("queued feedback", v, side -> jdbc.queryForObject("""
                select count(*) from task_queue
                where type = 'feedback.meal' and payload ->> 'mealId' = ?
                """, Integer.class, side.get("meal")), Integer.class)) {
            assertThat(queued).isEqualTo(2);
        }
    }

    @Test
    void safe_chat_card_replaces_all_suggestions_and_hydrates_from_current_food_ref() {
        Vars v = skippedMeal();
        seedFeedback(v);
        var initial = get(v, FEEDBACK).java().body();
        assertThat(initial.at("/data/suggestions/0/nutrients/0/amount").asDouble()).isEqualTo(75);
        assertThat(initial.at("/data/suggestions/1/nutrients").size()).isZero();

        // Python 사용자의 행은 녹화할 때만 있다. 재생에서 Python 쪽 {card} 는 쓰이지 않는다
        v.put("card", Recordings.mode() == Mode.PYTHON ? seedCard(v.python.get("meal")) : "", seedCard(v.java.get("meal")));
        var replaced = both("PUT", FEEDBACK + "/suggestions", json("user"), """
                {"food_card_id":"{card}"}
                """, v).java().body();
        assertThat(replaced.at("/data/suggestions").size()).isEqualTo(1);
        assertThat(replaced.at("/data/suggestions/0/foodName").asString()).isEqualTo("replacement");
        assertThat(replaced.at("/data/summary").asString()).isEqualTo("keep this summary");
        assertThat(replaced.at("/data/reasoning").asString()).isEqualTo("keep this reasoning");
        assertThat(get(v, FEEDBACK).java().body()).isEqualTo(replaced);
    }

    @Test
    void unsafe_feedback_masks_content_and_returns_medical_code_for_blocked_only() {
        Vars v = skippedMeal();
        seedFeedback(v);
        sql(v, "meal", "update meal_feedbacks set safety_status = 'BLOCKED' where meal_id = ?");
        var blocked = get(v, FEEDBACK).java().body();
        assertThat(blocked.at("/data/feedbackStatus").asString()).isEqualTo("READY");
        assertThat(blocked.at("/data/summary").isNull()).isTrue();
        assertThat(blocked.at("/data/reasoning").isNull()).isTrue();
        assertThat(blocked.at("/data/suggestions").size()).isZero();
        assertThat(blocked.at("/error/code").asString()).isEqualTo("MEDICAL_QUESTION_DETECTED");

        sql(v, "meal", "update meal_feedbacks set safety_status = 'REVIEW_REQUIRED' where meal_id = ?");
        var review = get(v, FEEDBACK).java().body();
        assertThat(review.at("/data/feedbackStatus").asString()).isEqualTo("PENDING");
        assertThat(review.at("/error").isNull()).isTrue();
    }

    @Test
    void checkin_replaces_same_offset_and_preserves_hunger_return() {
        Vars v = meal(user(), "meal");
        recordCheckin(v, """
                {"checkinOffsetHours":3,"satietyPct":62,"hungerReturnMinutes":90,"comment":"still full"}
                """);
        var updated = recordCheckin(v, """
                {"checkin_offset_hours":3,"satiety_pct":31,"comment":" "}
                """);
        assertThat(updated.java().body().at("/data/satietyPct").asInt()).isEqualTo(31);
        assertThat(updated.java().body().at("/data/hungerReturnMinutes").asInt()).isEqualTo(90);
        // 쪽마다 같은 단언 — Python 쪽은 녹화한 값
        for (Integer[] checkins : eachSide("checkins", v, side -> jdbc.queryForList(
                "select satiety_pct from satiety_checkins where meal_id = ?::uuid", Integer.class, side.get("meal"))
                .toArray(Integer[]::new), Integer[].class)) {
            assertThat(checkins).containsExactly(31);
        }
        for (String comment : eachSide("checkin comment", v, side -> jdbc.queryForObject(
                "select user_comment from satiety_logs where meal_id = ?::uuid", String.class, side.get("meal")),
                String.class)) {
            assertThat(comment).isEqualTo("still full");
        }
    }

    private Exchange recordCheckin(Vars v, String body) {
        return both("POST", CHECKINS, json("user"), body.getBytes(StandardCharsets.UTF_8), v,
                Set.of("/data/checkinId", "/data/mealId"));
    }

    private Vars skippedMeal() {
        return meal(user(), "meal", """
                {"mealType":"LUNCH","eatenAt":"2026-10-24T12:30:00+09:00","skipped":true}
                """);
    }

    private void seedFeedback(Vars v) {
        sql(v, "meal", """
                insert into meal_feedbacks (id, meal_id, user_id, body, reasoning, suggestions, safety_status)
                select gen_random_uuid(), id, user_id, 'keep this summary', 'keep this reasoning',
                       '[{"foodName":"soup","advice":"some soup","candidateFoodRefId":"MCT_SOUP"},
                         "malformed",
                         {"foodName":"fruit","advice":"some fruit","candidateFoodRefId":"missing"}]'::jsonb,
                       'SAFE'::safety_status
                from meals where id = ?
                """);
    }

    private String seedCard(String mealId) {
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID cardId = UUID.randomUUID();
        jdbc.update("""
                insert into chat_conversations (id, user_id, meal_id)
                select ?, user_id, id from meals where id = ?::uuid
                """, conversationId, mealId);
        jdbc.update("""
                insert into chat_messages (id, conversation_id, role, status, safety_status, text)
                values (?, ?, 'ASSISTANT', 'READY', 'SAFE', 'suggestion')
                """, messageId, conversationId);
        jdbc.update("""
                insert into chat_food_cards (id, message_id, position, food_name, advice, food_ref_id)
                values (?, ?, 0, 'replacement', 'replacement advice', 'MCT_BANANA')
                """, cardId, messageId);
        return cardId.toString();
    }
}
