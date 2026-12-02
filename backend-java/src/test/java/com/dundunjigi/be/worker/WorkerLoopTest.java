package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.support.IntegrationTest;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Python {@code test_worker_loop.py} 를 옮긴 것이다. 큐는 가짜가 아니라 실제 TaskQueue + DB 를 쓴다. */
class WorkerLoopTest extends IntegrationTest {

    private static final String TYPE = "test.fake";

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager txManager;

    private final AiClient ai = payload -> {
        throw new AssertionError("FakeJob 은 AiClient 를 쓰지 않는다");
    };
    private QueueProperties props;
    private Heartbeat heartbeat;
    private Path heartbeatFile;

    @BeforeEach
    void setUp(@TempDir Path tmp) throws IOException {
        jdbc.update("DELETE FROM task_queue");
        props = new QueueProperties(0.05, 3, 30, 120, 1, "");
        heartbeatFile = Files.createFile(tmp.resolve("worker-heartbeat"));
        heartbeat = new Heartbeat(heartbeatFile);
    }

    /** load → callAi → apply 를 각각 바꿀 수 있는 작업. */
    static class FakeJob implements Job<String, String> {
        Object loadResult = "ctx";
        Function<String, String> callAi = ctx -> "resp";
        BiFunction<ClaimedTask, String, Map<String, Object>> apply = (task, resp) -> Map.of("ok", resp);
        BiFunction<ClaimedTask, RuntimeException, Map<String, Object>> onAiError;
        final AtomicInteger aiCalls = new AtomicInteger();

        @Override
        public String type() {
            return TYPE;
        }

        @Override
        public Object load(ClaimedTask task) {
            return loadResult;
        }

        @Override
        public String callAi(String ctx, AiClient ai) {
            aiCalls.incrementAndGet();
            return callAi.apply(ctx);
        }

        @Override
        public Map<String, Object> apply(ClaimedTask task, String ctx, String response) {
            return apply.apply(task, response);
        }

        @Override
        public Map<String, Object> onAiError(ClaimedTask task, String ctx, RuntimeException exc) {
            if (onAiError == null) {
                return Job.super.onAiError(task, ctx, exc);
            }
            return onAiError.apply(task, exc);
        }
    }

    private WorkerLoop loop(Job<?, ?>... jobs) {
        return loop(queue, jobs);
    }

    private WorkerLoop loop(TaskQueue q, Job<?, ?>... jobs) {
        return new WorkerLoop(q, ai, new JobRegistry(List.of(jobs)), props, heartbeat);
    }

    private UUID insert(String type) {
        return jdbc.queryForObject(
                "INSERT INTO task_queue (id, type, payload) VALUES (gen_random_uuid(), ?, '{}'::jsonb) RETURNING id",
                UUID.class, type);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status::text AS status, attempts, lease_token, last_error,"
                + " result::text AS result FROM task_queue WHERE id = ?", id);
    }

    private Lease claim() {
        return queue.claim(Set.of(TYPE)).orElseThrow();
    }

    private int activeConnections() {
        return ((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections();
    }

    /** {@code laps} 바퀴만 돌고 멈추는 running. */
    private BooleanSupplier laps(int laps) {
        AtomicInteger left = new AtomicInteger(laps);
        return () -> left.getAndDecrement() > 0;
    }

    private static Function<String, String> failing() {
        return ctx -> {
            throw new IllegalStateException("boom");
        };
    }

    // ── processOne ───────────────────────────────────────────

    @Test
    void successCompletesWithTheApplyResult() {
        UUID id = insert(TYPE);
        loop(new FakeJob()).processOne(claim());

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("DONE");
        assertThat(row.get("result")).isEqualTo("{\"ok\": \"resp\"}");
    }

    @Test
    void skipCompletesWithoutCallingAi() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.loadResult = new Skip(Map.of("skipped", true));
        loop(job).processOne(claim());

        assertThat(row(id).get("status")).isEqualTo("DONE");
        assertThat(row(id).get("result")).isEqualTo("{\"skipped\": true}");
        assertThat(job.aiCalls).hasValue(0);
    }

    @Test
    void aiFailureWithoutOnAiErrorPropagates() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = failing();
        Lease lease = claim();

        assertThatThrownBy(() -> loop(job).processOne(lease)).isInstanceOf(IllegalStateException.class);
        assertThat(row(id).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void aiFailureWithOnAiErrorCompletesWithItsResult() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = failing();
        job.onAiError = (task, exc) -> Map.of("failed", exc.getClass().getSimpleName());
        loop(job).processOne(claim());

        assertThat(row(id).get("status")).isEqualTo("DONE");
        assertThat(row(id).get("result")).isEqualTo("{\"failed\": \"IllegalStateException\"}");
    }

    @Test
    void onAiErrorThatRethrowsPropagates() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = failing();
        job.onAiError = (task, exc) -> {
            throw exc;
        };
        Lease lease = claim();

        assertThatThrownBy(() -> loop(job).processOne(lease)).isInstanceOf(IllegalStateException.class);
        assertThat(row(id).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void applyFailurePropagatesAndRollsBackComplete() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.apply = (task, resp) -> {
            throw new IllegalStateException("apply");
        };
        Lease lease = claim();

        assertThatThrownBy(() -> loop(job).processOne(lease)).isInstanceOf(IllegalStateException.class);
        assertThat(row(id).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void noDbConnectionIsHeldWhileAiIsCalled() {
        insert(TYPE);
        FakeJob job = new FakeJob();
        List<Integer> seen = new ArrayList<>();
        job.callAi = ctx -> {
            seen.add(activeConnections());
            return "resp";
        };
        loop(job).processOne(claim());

        assertThat(seen).containsExactly(0);
    }

    // ── run ──────────────────────────────────────────────────

    @Test
    void lostLeaseIsNotRecordedAsFailure() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = ctx -> {
            // 다른 워커가 회수해 간 것처럼 토큰을 바꿔 둔다
            jdbc.update("UPDATE task_queue SET lease_token = ? WHERE id = ?", UUID.randomUUID(), id);
            return "resp";
        };
        loop(job).run(Set.of(TYPE), laps(1));

        Map<String, Object> row = row(id);
        assertThat(row.get("last_error")).isNull();
        assertThat(row.get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void oneFailureDoesNotStopTheWorker() {
        UUID first = insert(TYPE);
        UUID second = insert(TYPE);
        FakeJob job = new FakeJob();
        AtomicInteger n = new AtomicInteger();
        job.callAi = ctx -> {
            if (n.getAndIncrement() == 0) {
                throw new IllegalStateException("first fails");
            }
            return "resp";
        };
        // 처리 2건 뒤 멈춘다
        loop(job).run(Set.of(TYPE), () -> n.get() < 2);

        assertThat(row(first).get("status")).isEqualTo("PENDING");
        assertThat((String) row(first).get("last_error")).startsWith("IllegalStateException");
        assertThat(row(second).get("status")).isEqualTo("DONE");
    }

    @Test
    void claimErrorDoesNotStopTheWorker() {
        UUID id = insert(TYPE);
        AtomicInteger claims = new AtomicInteger();
        TaskQueue flaky = new TaskQueue(jdbc, txManager, props) {
            @Override
            public Optional<Lease> claim(Collection<String> types) {
                if (claims.getAndIncrement() == 0) {
                    throw new IllegalStateException("db down");
                }
                return super.claim(types);
            }
        };
        FakeJob job = new FakeJob();
        loop(flaky, job).run(Set.of(TYPE), () -> job.aiCalls.get() < 1);

        assertThat(claims.get()).isGreaterThanOrEqualTo(2);
        assertThat(row(id).get("status")).isEqualTo("DONE");
    }

    @Test
    void unknownTaskTypeIsRecordedAsFailure() {
        UUID id = insert("x");
        loop(new FakeJob()).run(Set.of("x"), laps(1));

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("last_error")).isEqualTo("IllegalArgumentException: 알 수 없는 작업 타입: x");
    }

    @Test
    void interruptReleasesTheLease() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = ctx -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        };
        try {
            loop(job).run(Set.of(TYPE), () -> true);
        } finally {
            Thread.interrupted(); // 테스트 스레드에 플래그를 남기지 않는다
        }

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(row.get("last_error")).isNull();
    }

    @Test
    void interruptDuringAiFailureSkipsOnAiErrorAndReleases() {
        UUID id = insert(TYPE);
        FakeJob job = new FakeJob();
        job.callAi = ctx -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        };
        job.onAiError = (task, exc) -> Map.of("failed", true);
        try {
            loop(job).run(Set.of(TYPE), () -> true);
        } finally {
            Thread.interrupted();
        }

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(row.get("result")).isNull();
    }

    @Test
    void everyLapBeatsTheHeartbeat() throws IOException {
        Files.setLastModifiedTime(heartbeatFile, FileTime.fromMillis(1_000));
        loop(new FakeJob()).run(Set.of(TYPE), laps(1));

        assertThat(Files.getLastModifiedTime(heartbeatFile).toMillis()).isGreaterThan(1_000);
    }

    // ── Heartbeat · JobRegistry ──────────────────────────────

    @Test
    void heartbeatFileFollowsTheOldestThread() throws Exception {
        Heartbeat hb = new Heartbeat(heartbeatFile);
        Thread stale = new Thread(hb::beat);
        stale.start();
        stale.join();
        long staleTime = Files.getLastModifiedTime(heartbeatFile).toMillis();
        Thread.sleep(50);
        hb.beat(); // 이 스레드는 방금 뛰었지만 가장 오래된 시각(stale)이 파일에 남는다
        assertThat(Files.getLastModifiedTime(heartbeatFile).toMillis()).isLessThanOrEqualTo(staleTime + 5);
    }

    @Test
    void registryRejectsDuplicateTypesAndUnknownLookups() {
        assertThatThrownBy(() -> new JobRegistry(List.of(new FakeJob(), new FakeJob())))
                .isInstanceOf(IllegalStateException.class);
        JobRegistry registry = new JobRegistry(List.of(new FakeJob()));
        assertThat(registry.types()).containsExactly(TYPE);
        assertThatThrownBy(() -> registry.get("nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("알 수 없는 작업 타입: nope");
        assertThat(new JobRegistry(List.of()).types()).isEmpty();
    }
}
