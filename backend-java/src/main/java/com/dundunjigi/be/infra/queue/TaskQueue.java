package com.dundunjigi.be.infra.queue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * PostgreSQL 테이블 큐. Python {@code DbTaskQueue} 와 같은 SQL 의미다.
 *
 * <p>워커는 작업을 lease 로 빌린다. {@link #claim} 이 {@code FOR UPDATE SKIP LOCKED} 로 행 하나를 집어
 * PROCESSING · 토큰 · 만료 시각을 쓰고 곧바로 커밋한다 — AI 를 기다리는 동안 트랜잭션도 커넥션도 쥐지 않는다.
 * 끝낼 때({@link #complete} · {@link #fail} · {@link #release})는 토큰이 자기 것일 때만 행을 바꾼다.
 *
 * <p>{@code @Transactional} 은 service 에서만 쓸 수 있어(ArchUnit) 경계를 {@link TransactionTemplate} 으로 연다.
 */
@Component
public class TaskQueue {

    private static final Logger log = LoggerFactory.getLogger(TaskQueue.class);

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    /** 이 lease 가 아직 유효한 행. 회수됐거나 이미 끝난 행이면 0행이 된다. */
    private static final String OWNED = "id = ? AND status = 'PROCESSING' AND lease_token = ?";

    /** status 는 native ENUM 이라 CASE 결과 타입을 못 박는다 (Python {@code _retry_or_quarantine}). */
    private static final String RETRY_OR_QUARANTINE =
            "(CASE WHEN attempts >= ? THEN 'FAILED' ELSE 'PENDING' END)::task_status";

    /** 30s → 60s. attempts 는 claim 때 이미 1 올라 있으므로 첫 실패가 2^0 이다. */
    private static final String BACKOFF = "make_interval(0,0,0,0,0,0, ? * power(2, attempts - 1))";

    private final JdbcTemplate jdbc;
    private final QueueProperties props;
    private final TransactionTemplate tx;
    private final TransactionTemplate readOnly;
    // payload · result 를 그대로 옮길 뿐이라 전역 매퍼의 설정이 필요 없다.
    private final JsonMapper json = JsonMapper.builder().build();

    public TaskQueue(JdbcTemplate jdbc, PlatformTransactionManager txManager, QueueProperties props) {
        this.jdbc = jdbc;
        this.props = props;
        this.tx = new TransactionTemplate(txManager);
        this.readOnly = new TransactionTemplate(txManager);
        this.readOnly.setReadOnly(true);
    }

    /** 만료된 lease 를 회수한 뒤 {@code types} 중 작업 하나를 빌린다. 빌린 사실은 곧바로 커밋한다. */
    public Optional<Lease> claim(Collection<String> types) {
        if (types.isEmpty()) {
            return Optional.empty(); // 맡은 타입이 없다 — 회수도 하지 않는다(다른 워커가 한다)
        }
        tx.executeWithoutResult(s -> jdbc.update(
                "UPDATE task_queue SET status = " + RETRY_OR_QUARANTINE
                        + ", last_error = 'LeaseExpired: lease 안에 끝내지 못했다(워커 종료 또는 지연)'"
                        + ", next_run_at = now() + " + BACKOFF
                        + ", lease_token = NULL, lease_expires_at = NULL, updated_at = now()"
                        + " WHERE status = 'PROCESSING' AND lease_expires_at < now()",
                props.maxAttempts(), props.backoffBaseSec()));
        String[] typeArray = types.toArray(String[]::new);
        return tx.execute(s -> {
            List<ClaimedTask> rows = jdbc.query(
                    con -> {
                        var ps = con.prepareStatement(
                                "SELECT id, type, payload::text AS payload, attempts FROM task_queue"
                                        + " WHERE status = 'PENDING' AND next_run_at <= now() AND type = ANY (?)"
                                        // ix_task_queue_pending(next_run_at, created_at) 와 같은 순서여야 한다 (Python claim 주석)
                                        + " ORDER BY next_run_at, created_at LIMIT 1 FOR UPDATE SKIP LOCKED");
                        ps.setArray(1, con.createArrayOf("text", typeArray));
                        return ps;
                    },
                    (rs, i) -> new ClaimedTask(
                            rs.getObject("id", UUID.class),
                            rs.getString("type"),
                            json.readValue(rs.getString("payload"), MAP),
                            rs.getInt("attempts")));
            if (rows.isEmpty()) {
                return Optional.<Lease>empty();
            }
            ClaimedTask task = rows.get(0);
            UUID token = UUID.randomUUID();
            // 집을 때 센다. 워커를 죽이는 작업은 실패를 기록할 기회가 없어서 실패 때만 세면 끝없이 되살아난다.
            jdbc.update(
                    "UPDATE task_queue SET status = 'PROCESSING', attempts = attempts + 1, lease_token = ?,"
                            + " lease_expires_at = now() + make_interval(0,0,0,0,0,0, ?), updated_at = now()"
                            + " WHERE id = ?",
                    token, props.leaseSec(), task.id());
            return Optional.of(new Lease(task, token));
        });
    }

    /** {@code load} 단계용. 읽기 전용 트랜잭션이고 <b>항상 롤백</b>한다 — 읽기만 하라는 뜻을 구조로 강제한다. */
    public <T> T read(Supplier<T> work) {
        return readOnly.execute(s -> {
            try {
                return work.get();
            } finally {
                s.setRollbackOnly();
            }
        });
    }

    /**
     * {@code work} 의 도메인 쓰기와 DONE 을 한 트랜잭션으로 커밋한다. {@code work} 가 돌려준 값이 result 다.
     * lease 가 이미 내 것이 아니면 {@link LeaseLostException} — 도메인 쓰기까지 롤백된다.
     */
    public void complete(Lease lease, Supplier<Map<String, Object>> work) {
        tx.executeWithoutResult(s -> {
            Map<String, Object> result = work.get();
            // Python 은 result=None 을 SQL NULL 이 아니라 JSON null 로 쓴다 (JSONB none_as_null 기본값 False)
            String resultJson = result == null ? "null" : json.writeValueAsString(result);
            int done = jdbc.update(
                    "UPDATE task_queue SET status = 'DONE', result = ?::jsonb, finished_at = now(),"
                            + " updated_at = now(), lease_token = NULL, lease_expires_at = NULL WHERE " + OWNED,
                    resultJson, lease.task().id(), lease.token());
            if (done != 1) {
                throw new LeaseLostException("task " + lease.task().id());
            }
        });
    }

    /** 실패를 기록하고 lease 를 놓는다. 재시도할지 격리할지 여기서 정한다. 기록이 안 돼도 던지지 않는다. */
    public void fail(Lease lease, Throwable exc) {
        boolean nonRetryable = exc instanceof NonRetryableException;
        String status = nonRetryable ? "'FAILED'::task_status" : RETRY_OR_QUARANTINE;
        try {
            tx.executeWithoutResult(s -> {
                List<Object> args = new ArrayList<>();
                if (!nonRetryable) {
                    args.add(props.maxAttempts());
                }
                args.addAll(List.of(FailureMessage.of(exc), props.backoffBaseSec(), lease.task().id(), lease.token()));
                jdbc.update(
                        "UPDATE task_queue SET status = " + status + ", last_error = ?, next_run_at = now() + "
                                + BACKOFF + ", lease_token = NULL, lease_expires_at = NULL, updated_at = now()"
                                + " WHERE " + OWNED,
                        args.toArray());
            });
        } catch (RuntimeException e) {
            log.error("작업 실패를 기록하지 못했다. lease 가 지나면 회수된다. ({})", e.getClass().getSimpleName());
        }
    }

    /** 종료 신호로 처리를 놓는다. 실패가 아니므로 이번 시도를 세지 않는다. */
    public void release(Lease lease) {
        try {
            tx.executeWithoutResult(s -> jdbc.update(
                    "UPDATE task_queue SET status = 'PENDING', attempts = attempts - 1, next_run_at = now(),"
                            + " lease_token = NULL, lease_expires_at = NULL, updated_at = now() WHERE " + OWNED,
                    lease.task().id(), lease.token()));
        } catch (RuntimeException e) {
            log.error("작업을 반납하지 못했다. lease 가 지나면 회수된다. ({})", e.getClass().getSimpleName());
        }
    }
}
