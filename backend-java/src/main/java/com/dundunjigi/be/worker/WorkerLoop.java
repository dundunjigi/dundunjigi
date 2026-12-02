package com.dundunjigi.be.worker;

import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.LeaseLostException;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 큐 폴링 루프. Python {@code worker/loop.py}.
 *
 * <p><b>커밋 시점이 이 클래스의 전부다.</b> 작업 하나를 세 단계로 돌린다.
 * <ul>
 *   <li>load — {@code queue.read()}: 읽기만 한다. 끝나면 롤백</li>
 *   <li>callAi — 트랜잭션 없음: AI 를 기다리는 동안 커넥션을 쥐지 않는다</li>
 *   <li>apply — {@code queue.complete()}: 도메인 쓰기 + DONE 을 한 트랜잭션으로 커밋</li>
 * </ul>
 * 어디서든 예외가 나면 {@link TaskQueue#fail} 로 넘긴다. 종료 신호(스레드 interrupt)면 시도를 세지 않고 놓는다.
 * lease 를 잃었으면 아무것도 기록하지 않는다. 로그에는 타입 · 예외 클래스명만 남긴다 — 예외 메시지에는 SQL 값이 실릴 수 있다.
 */
@Component
public class WorkerLoop {

    private static final Logger log = LoggerFactory.getLogger("worker");

    private final TaskQueue queue;
    private final AiClient ai;
    private final JobRegistry jobs;
    private final QueueProperties props;
    private final Heartbeat heartbeat;

    public WorkerLoop(TaskQueue queue, AiClient ai, JobRegistry jobs, QueueProperties props, Heartbeat heartbeat) {
        this.queue = queue;
        this.ai = ai;
        this.jobs = jobs;
        this.props = props;
        this.heartbeat = heartbeat;
    }

    /** 빌려 온 작업 하나를 세 단계로 처리한다. 트랜잭션은 단계마다 따로 연다. 실패는 던진다 — 기록은 {@link #run} 이 한다. */
    public void processOne(Lease lease) {
        ClaimedTask task = lease.task();
        @SuppressWarnings("unchecked")
        Job<Object, Object> job = (Job<Object, Object>) jobs.get(task.type());

        Object ctx = queue.read(() -> job.load(task));
        if (ctx instanceof Skip skip) {
            queue.complete(lease, skip::result);
            return;
        }

        Object response;
        try {
            response = job.callAi(ctx, ai);
        } catch (RuntimeException exc) {
            // 종료 신호는 도메인 결과로 기록하지 않는다 — run 이 lease 를 놓는다 (Python 은 KeyboardInterrupt 가 on_ai_error 를 건너뛴다).
            if (Thread.currentThread().isInterrupted()) {
                throw exc;
            }
            // onAiError 기본 구현은 다시 던진다 — complete 트랜잭션이 롤백되고 run 이 fail 로 기록한다.
            queue.complete(lease, () -> job.onAiError(task, ctx, exc));
            return;
        }
        queue.complete(lease, () -> job.apply(task, ctx, response));
    }

    public void run(Set<String> types, BooleanSupplier running) {
        log.info("워커 시작. 큐를 폴링한다.");
        try {
            while (running.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                heartbeat.beat();

                Optional<Lease> claimed;
                try {
                    claimed = queue.claim(types);
                } catch (RuntimeException e) {
                    // DB 다운 · 테이블 부재 · 커넥션 풀 고갈. 안 쉬면 이 실패만 CPU 를 태운다.
                    log.error("작업을 집지 못했다. 잠시 뒤 다시 시도한다. ({})", e.getClass().getSimpleName());
                    if (!sleep()) {
                        return;
                    }
                    continue;
                }
                if (claimed.isEmpty()) {
                    if (!sleep()) {
                        return;
                    }
                    continue;
                }

                Lease lease = claimed.get();
                try {
                    processOne(lease);
                } catch (LeaseLostException e) {
                    log.warn("lease 를 잃었다 type={} — 다른 워커가 회수해 맡았다. 이번 결과는 버린다.", lease.task().type());
                    continue;
                } catch (RuntimeException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        // 플래그가 선 채로는 커넥션을 못 얻을 수 있다 — 잠시 내리고 release 뒤 되세운다.
                        Thread.interrupted();
                        try {
                            queue.release(lease);
                        } finally {
                            Thread.currentThread().interrupt();
                        }
                        return;
                    }
                    log.error("작업 처리 실패 type={} error={}. 재시도에 맡긴다.",
                            lease.task().type(), e.getClass().getSimpleName());
                    queue.fail(lease, e);
                    continue;
                }
                // DONE 커밋이 끝난 뒤에 찍어야 로그와 사실이 맞는다.
                log.info("작업 완료 type={}", lease.task().type());
            }
        } finally {
            heartbeat.forget();
            log.info("워커 종료.");
        }
    }

    private boolean sleep() {
        try {
            Thread.sleep((long) (props.pollIntervalSec() * 1000));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
