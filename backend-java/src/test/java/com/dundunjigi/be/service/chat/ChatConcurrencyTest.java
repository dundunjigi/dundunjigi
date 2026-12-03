package com.dundunjigi.be.service.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.domain.chat.ChatMessageRole;
import com.dundunjigi.be.domain.chat.ChatMessageStatus;
import com.dundunjigi.be.repository.ChatRepository;
import com.dundunjigi.be.support.IntegrationTest;
import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code backend/app/tests/test_chat_concurrency.py} 의 시나리오를 실제 커밋으로 옮긴다. */
class ChatConcurrencyTest extends IntegrationTest {

    @Autowired ChatService service;
    @Autowired ChatRepository chats;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired DataSource dataSource;

    private ExecutorService pool;
    private UUID user;

    @BeforeEach
    void setUp() {
        pool = Executors.newSingleThreadExecutor();
        user = UUID.randomUUID();
        jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, '동시성', 174, 700)", user);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
        jdbc.update("delete from task_queue where type = 'chat.reply' and payload ->> 'messageId' in ("
                + "select m.id::text from chat_messages m join chat_conversations c on c.id = m.conversation_id"
                + " where c.user_id = ?)", user);
        jdbc.update("delete from users where id = ?", user);
    }

    private static void assertBlocked(Future<?> future) {
        assertThatThrownBy(() -> future.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
    }

    @Test
    void concurrentStartsBothSucceedAndOneStaysOpen() throws Exception {
        var second = new AtomicReference<Future<ConversationView>>();
        transactions.executeWithoutResult(status -> {
            assertThat(chats.lockUser(user)).isTrue();
            second.set(pool.submit(() -> service.start(user, null)));
            assertBlocked(second.get());
            chats.closeOpenConversation(user);
            chats.createConversation(user, null);
        });
        second.get().get(10, TimeUnit.SECONDS);
        assertThat(jdbc.queryForObject("select count(*) || '/' || count(*) filter (where closed_at is null)"
                + " from chat_conversations where user_id = ?", String.class, user)).isEqualTo("2/1");
    }

    @Test
    void userLockDoesNotBlockForeignKeyWrites() {
        transactions.executeWithoutResult(status -> {
            assertThat(chats.lockUser(user)).isTrue();
            Future<?> insert = pool.submit(() -> jdbc.update(
                    "insert into medication_snapshots (id, user_id, stage) values (gen_random_uuid(), ?, 'MAINTENANCE')",
                    user));
            try {
                insert.get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new AssertionError("users FK 쓰기가 막혔다", e);
            }
        });
    }

    @Test
    void concurrentSendsAcceptOnlyOne() {
        UUID conversation = service.start(user, null).conversationId();
        var second = new AtomicReference<Future<SendMessageView>>();
        transactions.executeWithoutResult(status -> {
            assertThat(chats.lockOpenConversation(user, conversation)).isTrue();
            second.set(pool.submit(() -> service.send(user, conversation, "둘째")));
            assertBlocked(second.get());
            chats.addMessage(conversation, ChatMessageRole.ASSISTANT, ChatMessageStatus.GENERATING, null, null);
        });
        assertThatThrownBy(() -> second.get().get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(ChatException.class)
                .extracting(e -> ((ChatException) e).reason()).isEqualTo(ChatException.Reason.REPLY_IN_PROGRESS);
    }

    @Test
    void sendToConversationBeingClosedIsNotFound() {
        UUID conversation = service.start(user, null).conversationId();
        var send = new AtomicReference<Future<SendMessageView>>();
        transactions.executeWithoutResult(status -> {
            chats.closeOpenConversation(user);
            send.set(pool.submit(() -> service.send(user, conversation, "질문")));
            assertBlocked(send.get());
        });
        assertThatThrownBy(() -> send.get().get(10, TimeUnit.SECONDS)).cause()
                .isInstanceOf(ChatException.class)
                .extracting(e -> ((ChatException) e).reason()).isEqualTo(ChatException.Reason.NOT_FOUND);
        assertThat(jdbc.queryForObject("select count(*) from chat_messages where conversation_id = ?", Integer.class,
                conversation)).isZero();
    }

    @Test
    void sendDoesNotOverwriteReplyCommittedMeanwhile() throws Exception {
        UUID conversation = service.start(user, null).conversationId();
        UUID reply = service.send(user, conversation, "첫 질문").assistantMessageId();
        // 만료된 답이라, 잠그지 않고 읽으면 FAILED 로 덮어쓴다
        jdbc.update("update chat_messages set created_at = clock_timestamp() - interval '121 seconds' where id = ?",
                reply);
        var send = new AtomicReference<Future<SendMessageView>>();
        transactions.executeWithoutResult(status -> {
            jdbc.update("update chat_messages set status = 'READY', text = '답', safety_status = 'SAFE' where id = ?",
                    reply);
            send.set(pool.submit(() -> service.send(user, conversation, "다음 질문")));
            assertBlocked(send.get());
        });
        send.get().get(10, TimeUnit.SECONDS);
        assertThat(jdbc.queryForObject("select status::text || '/' || text from chat_messages where id = ?",
                String.class, reply)).isEqualTo("READY/답");
    }

    /** 혼합 배포 — Python 이 쥔 대화 잠금에 Java 전송이 줄을 선다. SQL 은 {@code crud/chat.py::lock_open_conversation}. */
    @Test
    void sendWaitsForPythonConversationLock() throws Exception {
        UUID conversation = service.start(user, null).conversationId();
        try (Connection python = dataSource.getConnection()) {
            python.setAutoCommit(false);
            try (var lock = python.prepareStatement("select id from chat_conversations"
                    + " where id = ? and user_id = ? and closed_at is null for no key update")) {
                lock.setObject(1, conversation);
                lock.setObject(2, user);
                try (var row = lock.executeQuery()) {
                    assertThat(row.next()).isTrue();
                }
            }
            Future<SendMessageView> send = pool.submit(() -> service.send(user, conversation, "질문"));
            assertBlocked(send);
            python.rollback();
            send.get(10, TimeUnit.SECONDS);
        }
    }
}
