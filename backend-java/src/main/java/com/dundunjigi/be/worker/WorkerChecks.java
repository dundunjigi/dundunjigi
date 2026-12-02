package com.dundunjigi.be.worker;

import com.dundunjigi.be.core.config.DbProperties;
import com.dundunjigi.be.infra.ai.AiProperties;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.storage.StorageProperties;
import java.util.List;
import java.util.Set;

/** 워커 기동 검사. Python {@code check_lease} · {@code check_threads} 와 같은 규칙이다. 어기면 {@link IllegalStateException}. */
public final class WorkerChecks {

    private WorkerChecks() {}

    public static void verify(
            QueueProperties queue, AiProperties ai, StorageProperties storage, DbProperties db, Set<String> registered) {
        // lease 가 AI 타임아웃보다 길어야 한다. 아니면 정상 작업이 처리 도중 회수돼 두 번 돈다.
        if (queue.leaseSec() <= ai.timeoutSec()) {
            throw new IllegalStateException(
                    "QUEUE_LEASE_SEC(" + queue.leaseSec() + ") 는 AI_TIMEOUT_SEC(" + ai.timeoutSec() + ") 보다 커야 한다");
        }
        // 스레드 하나는 한순간에 커넥션을 하나씩만 쓴다. 상한을 넘기면 남는 스레드는 커넥션을 기다리며 서 있을 뿐이다.
        int limit = db.poolSize() + db.maxOverflow();
        if (queue.workerThreads() < 1 || queue.workerThreads() > limit) {
            throw new IllegalStateException("QUEUE_WORKER_THREADS(" + queue.workerThreads()
                    + ") 는 1 이상, DB_POOL_SIZE + DB_MAX_OVERFLOW(" + limit + ") 이하여야 한다");
        }
        Set<String> types = queue.javaTaskTypeSet();
        if (types.isEmpty()) {
            throw new IllegalStateException("JAVA_TASK_TYPES 가 비었다 — Java 워커가 집을 작업이 없다");
        }
        List<String> missing = types.stream().filter(t -> !registered.contains(t)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("JAVA_TASK_TYPES 에 구현이 없는 타입이 있다: " + String.join(", ", missing));
        }
        if (!"local".equals(storage.type())) {
            throw new IllegalStateException("STORAGE_TYPE=" + storage.type() + " 는 Java 에서 아직 지원하지 않는다 (M3b)");
        }
    }
}
