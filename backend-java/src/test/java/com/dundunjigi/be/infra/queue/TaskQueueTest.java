package com.dundunjigi.be.infra.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.support.IntegrationTest;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Python {@code test_task_queue.py} 의 claim 이후 시나리오를 옮긴 것이다. 시각은 DB now() 기준으로 비교한다. */
class TaskQueueTest extends IntegrationTest {

    private static final List<String> MEAL = List.of("meal.analyze");

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM task_queue");
    }

    private UUID insert(String type, String payloadJson) {
        return jdbc.queryForObject(
                "INSERT INTO task_queue (id, type, payload) VALUES (gen_random_uuid(), ?, ?::jsonb) RETURNING id",
                UUID.class, type, payloadJson);
    }

    private UUID insert() {
        return insert("meal.analyze", "{\"mealId\": \"m1\"}");
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status::text AS status, attempts, lease_token, lease_expires_at, next_run_at,"
                + " last_error, result::text AS result, finished_at, now() AS now FROM task_queue WHERE id = ?", id);
    }

    /** DB 시계 기준 {@code column - now()} 초. */
    private double secondsFromNow(UUID id, String column) {
        return jdbc.queryForObject(
                "SELECT extract(epoch FROM (" + column + " - now())) FROM task_queue WHERE id = ?", Double.class, id);
    }

    private Lease claimOne() {
        return queue.claim(MEAL).orElseThrow();
    }

    private void pullForward(UUID id) {
        jdbc.update("UPDATE task_queue SET next_run_at = now() WHERE id = ?", id);
    }

    // ── claim ────────────────────────────────────────────────

    @Test
    void claimReturnsNoneOnEmptyQueue() {
        assertThat(queue.claim(MEAL)).isEmpty();
    }

    @Test
    void claimCommitsProcessingWithAFreshLease() {
        UUID id = insert();
        Lease lease = claimOne();

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PROCESSING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("lease_token")).isEqualTo(lease.token());
        assertThat(secondsFromNow(id, "lease_expires_at")).isBetween(115.0, 125.0);
        assertThat(lease.task().id()).isEqualTo(id);
        assertThat(lease.task().attempts()).isZero();
        assertThat(lease.task().payload()).isEqualTo(Map.of("mealId", "m1"));
    }

    @Test
    void claimLeavesNoConnectionCheckedOut() {
        insert();
        claimOne();
        assertThat(((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections()).isZero();
    }

    @Test
    void claimedTaskIsNotHandedOutTwice() {
        insert();
        assertThat(queue.claim(MEAL)).isPresent();
        assertThat(queue.claim(MEAL)).isEmpty();
    }

    @Test
    void claimSkipsARowAnotherWorkerIsClaiming() throws Exception {
        UUID first = insert();
        UUID second = insert();
        try (Connection other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            UUID locked;
            try (PreparedStatement ps = other.prepareStatement(
                            "SELECT id FROM task_queue WHERE status = 'PENDING' ORDER BY next_run_at, created_at"
                                    + " LIMIT 1 FOR UPDATE");
                    ResultSet rs = ps.executeQuery()) {
                rs.next();
                locked = rs.getObject(1, UUID.class);
            }
            Optional<Lease> lease = queue.claim(MEAL);
            other.rollback();

            assertThat(lease).isPresent();
            assertThat(lease.get().task().id()).isNotEqualTo(locked).isIn(first, second);
        }
    }

    @Test
    void taskScheduledInTheFutureIsNotClaimed() {
        UUID id = insert();
        jdbc.update("UPDATE task_queue SET next_run_at = now() + interval '1 hour' WHERE id = ?", id);
        assertThat(queue.claim(MEAL)).isEmpty();
    }

    @Test
    void claimOnlyPicksListedTypes() {
        UUID meal = insert("meal.analyze", "{}");
        UUID feedback = insert("feedback.meal", "{}");

        Lease lease = queue.claim(List.of("feedback.meal")).orElseThrow();

        assertThat(lease.task().id()).isEqualTo(feedback);
        assertThat(row(meal).get("status")).isEqualTo("PENDING");
        assertThat(row(meal).get("attempts")).isEqualTo(0);
    }

    @Test
    void claimWithNoTypesReturnsEmpty() {
        insert();
        assertThat(queue.claim(List.of())).isEmpty();
    }

    // ── read / complete ──────────────────────────────────────

    @Test
    void readSessionNeverCommits() {
        UUID id = insert();
        // 읽기 전용 트랜잭션이라 쓰기는 거부되거나 롤백된다. 어느 쪽이든 남지 않아야 한다.
        try {
            queue.read(() -> jdbc.update("UPDATE task_queue SET last_error = 'x'"));
        } catch (RuntimeException expected) {
            // read-only 트랜잭션의 쓰기 거부
        }
        assertThat(row(id).get("last_error")).isNull();
    }

    @Test
    void readReturnsTheWorkValue() {
        assertThat(queue.read(() -> 42)).isEqualTo(42);
    }

    @Test
    void completeCommitsDoneWithTheResultAndClearsTheLease() {
        UUID id = insert();
        Lease lease = claimOne();

        queue.complete(lease, () -> Map.of("ok", true));

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("DONE");
        assertThat(row.get("result")).isEqualTo("{\"ok\": true}");
        assertThat(row.get("finished_at")).isNotNull();
        assertThat(row.get("lease_token")).isNull();
        assertThat(row.get("lease_expires_at")).isNull();
    }

    @Test
    void completeWithNullResultStoresJsonNull() {
        // Python 은 result=None 을 JSON null 로 쓴다 (SQLAlchemy JSONB 기본값)
        UUID id = insert();
        queue.complete(claimOne(), () -> null);
        assertThat(row(id).get("status")).isEqualTo("DONE");
        assertThat(row(id).get("result")).isEqualTo("null");
    }

    @Test
    void completeCommitsDomainWritesWithDone() {
        UUID id = insert();
        Lease lease = claimOne();

        queue.complete(lease, () -> {
            insert("domain.write", "{}");
            return Map.of("ok", true);
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM task_queue WHERE type = 'domain.write'", Integer.class))
                .isEqualTo(1);
        assertThat(row(id).get("status")).isEqualTo("DONE");
    }

    @Test
    void completeWithALostLeaseRollsBackDomainWrites() {
        UUID id = insert();
        Lease lease = claimOne();
        jdbc.update("UPDATE task_queue SET lease_token = gen_random_uuid() WHERE id = ?", id);

        assertThatThrownBy(() -> queue.complete(lease, () -> {
                    insert("domain.write", "{}");
                    return Map.of();
                }))
                .isInstanceOf(LeaseLostException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM task_queue WHERE type = 'domain.write'", Integer.class))
                .isZero();
        assertThat(row(id).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void completeThatFailsToCommitRaisesAndLeavesTheLease() {
        UUID id = insert();
        Lease lease = claimOne();

        assertThatThrownBy(() -> queue.complete(lease, () -> {
                    throw new IllegalStateException("work failed");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("work failed");

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PROCESSING");
        assertThat(row.get("lease_token")).isEqualTo(lease.token());
    }

    // ── fail / release ───────────────────────────────────────

    @Test
    void failReturnsTheTaskToPendingWithBackoff() {
        UUID id = insert();
        Lease lease = claimOne();

        queue.fail(lease, new IllegalStateException("boom"));

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(secondsFromNow(id, "next_run_at")).isBetween(25.0, 35.0);
        assertThat(row.get("lease_token")).isNull();
        assertThat(row.get("last_error")).isEqualTo("IllegalStateException: boom");
    }

    @Test
    void secondFailureBacksOffLonger() {
        UUID id = insert();
        queue.fail(claimOne(), new IllegalStateException("boom"));
        pullForward(id);
        queue.fail(claimOne(), new IllegalStateException("boom"));

        assertThat(row(id).get("status")).isEqualTo("PENDING");
        assertThat(secondsFromNow(id, "next_run_at")).isBetween(55.0, 65.0);
    }

    @Test
    void taskIsQuarantinedAfterMaxAttempts() {
        UUID id = insert();
        for (int i = 0; i < 3; i++) {
            pullForward(id);
            queue.fail(claimOne(), new IllegalStateException("boom"));
        }
        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(3);
    }

    @Test
    void nonRetryableFailureIsQuarantinedOnTheFirstAttempt() {
        UUID id = insert();
        queue.fail(claimOne(), new NonRetryableException("4xx"));

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("last_error")).isEqualTo("NonRetryableException: 4xx");
    }

    @Test
    void lateFailureDoesNotReviveADoneTask() {
        UUID id = insert();
        Lease lease = claimOne();
        queue.complete(lease, () -> Map.of("ok", true));

        queue.fail(lease, new IllegalStateException("late"));

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("DONE");
        assertThat(row.get("last_error")).isNull();
    }

    @Test
    void releaseDoesNotConsumeAnAttempt() {
        UUID id = insert();
        queue.release(claimOne());

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(secondsFromNow(id, "next_run_at")).isLessThanOrEqualTo(0.0);
        assertThat(row.get("lease_token")).isNull();
    }

    // ── lease 만료 회수 ──────────────────────────────────────

    private void expire(UUID id) {
        jdbc.update("UPDATE task_queue SET lease_expires_at = now() - interval '1 second' WHERE id = ?", id);
    }

    @Test
    void expiredLeaseIsReclaimedByTheNextClaim() {
        UUID id = insert();
        claimOne();
        expire(id);

        // 다른 타입 목록으로 claim 해도 회수는 일어난다
        assertThat(queue.claim(List.of("feedback.meal"))).isEmpty();

        Map<String, Object> row = row(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("last_error")).isEqualTo("LeaseExpired: lease 안에 끝내지 못했다(워커 종료 또는 지연)");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("lease_token")).isNull();
        assertThat(secondsFromNow(id, "next_run_at")).isBetween(25.0, 35.0);
    }

    @Test
    void expiredLeaseAtMaxAttemptsIsQuarantined() {
        UUID id = insert();
        jdbc.update("UPDATE task_queue SET status = 'PROCESSING', attempts = 3, lease_token = gen_random_uuid(),"
                + " lease_expires_at = now() - interval '1 second' WHERE id = ?", id);

        queue.claim(MEAL);

        assertThat(row(id).get("status")).isEqualTo("FAILED");
    }

    @Test
    void liveLeaseIsNotReclaimed() {
        UUID id = insert();
        claimOne();

        assertThat(queue.claim(MEAL)).isEmpty();

        assertThat(row(id).get("status")).isEqualTo("PROCESSING");
    }
}
