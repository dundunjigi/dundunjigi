package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.dundunjigi.be.domain.chat.ChatReplyTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiRequestRejectedException;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.repository.ChatRepository;
import com.dundunjigi.be.service.chat.ChatReplyWorkerService;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.WorkerLoop;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ChatReplyJobTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> SAFE = Map.of("text", "답", "safetyStatus", "SAFE",
            "modelVersion", "m");

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired JobRegistry registry;
    @Autowired ChatReplyWorkerService service;
    @Autowired ChatRepository chats;
    @Autowired TransactionTemplate transactions;
    @TempDir Path tmp;

    private final UUID user = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID reply = UUID.randomUUID();
    private final UUID task = UUID.randomUUID();

    @BeforeEach
    void seed() {
        jdbc.update("delete from task_queue where type = ?", ChatReplyTask.TYPE);
        jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, 'test', 175, 500)", user);
        jdbc.update("insert into chat_conversations (id, user_id) values (?, ?)", conversation, user);
        jdbc.update("insert into chat_messages (id, conversation_id, role, status, text)"
                + " values (gen_random_uuid(), ?, 'USER', 'READY', '질문')", conversation);
        jdbc.update("insert into chat_messages (id, conversation_id, role, status)"
                + " values (?, ?, 'ASSISTANT', 'GENERATING')", reply, conversation);
        jdbc.update("insert into task_queue (id, type, payload) values (?, ?, ?::jsonb)", task, ChatReplyTask.TYPE,
                JSON.writeValueAsString(Map.of("messageId", reply.toString())));
    }

    @AfterEach
    void clean() {
        jdbc.update("delete from task_queue where id = ?", task);
        jdbc.update("delete from users where id = ?", user);
    }

    @Test
    void registeredUnderThePythonTaskType() {
        assertThat(registry.types()).contains("chat.reply");
    }

    @Test
    void loadRequiresTheQueueTransaction() {
        assertThatThrownBy(() -> service.load(reply, 0)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aiFailureFailsTheReplyAndFinishesTheTaskWithoutRetry(boolean rejected) {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException failure = rejected ? new AiRequestRejectedException(422, "/chat")
                : new AiUnavailableException("boom");

        process(() -> {
            calls.incrementAndGet();
            throw failure;
        });

        assertThat(calls).hasValue(1);
        assertThat(taskRow()).isEqualTo("DONE/1/null");
        assertThat(result()).containsEntry("status", "FAILED")
                .containsEntry("reason", "AI_ERROR:" + failure.getClass().getSimpleName())
                .containsEntry("messageId", reply.toString());
        assertThat(replyRow()).isEqualTo("FAILED/null/null");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lateAnswerOrErrorDoesNotTouchAReplyThatAlreadyFailed(boolean error) {
        process(() -> {
            jdbc.update("update chat_messages set status = 'FAILED' where id = ?", reply);
            if (error) {
                throw new AiUnavailableException("boom");
            }
            return SAFE;
        });

        assertThat(result()).isEqualTo(Map.of("skipped", "STALE"));
        assertThat(replyRow()).isEqualTo("FAILED/null/null");
    }

    /** A-2 가 만료 처리를 쥐고 있는 동안 apply 는 기다렸다가 커밋된 FAILED 를 본다. */
    @Test
    void applyWaitsForTheApiLockAndSeesItsResult() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            var processing = new AtomicReference<Future<?>>();
            var locked = new CountDownLatch(1);
            var answered = new CountDownLatch(1);
            processing.set(pool.submit(() -> process(() -> {
                answered.countDown();
                await(locked);
                return SAFE;
            })));
            assertThat(answered.await(10, TimeUnit.SECONDS)).isTrue();
            transactions.executeWithoutResult(status -> {
                assertThat(chats.lockGeneratingReply(conversation)).isPresent();
                locked.countDown();
                assertThatThrownBy(() -> processing.get().get(1, TimeUnit.SECONDS))
                        .isInstanceOf(TimeoutException.class);
                chats.failMessage(reply);
            });
            processing.get().get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(result()).isEqualTo(Map.of("skipped", "STALE"));
        assertThat(replyRow()).isEqualTo("FAILED/null/null");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout");
            }
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void process(Supplier<Map<String, Object>> answer) {
        Lease lease = queue.claim(Set.of(ChatReplyTask.TYPE)).orElseThrow();
        assertThat(lease.task().id()).isEqualTo(task);
        AiClient ai = mock(AiClient.class, invocation -> {
            assertThat(invocation.getMethod().getName()).isEqualTo("chat");
            return answer.get();
        });
        new WorkerLoop(queue, ai, registry, new QueueProperties(0.05, 3, 30, 120, 1, ""),
                new Heartbeat(tmp.resolve("heartbeat"))).processOne(lease);
    }

    private String taskRow() {
        return jdbc.queryForObject("select status::text || '/' || attempts || '/' || coalesce(last_error, 'null')"
                + " from task_queue where id = ?", String.class, task);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> result() {
        return JSON.readValue(jdbc.queryForObject("select result::text from task_queue where id = ?",
                String.class, task), Map.class);
    }

    private String replyRow() {
        return jdbc.queryForObject("select status::text || '/' || coalesce(text, 'null') || '/'"
                + " || coalesce(safety_status::text, 'null') from chat_messages where id = ?", String.class, reply);
    }
}
