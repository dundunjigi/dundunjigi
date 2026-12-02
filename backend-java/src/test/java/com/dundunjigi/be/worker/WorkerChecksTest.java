package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.config.DbProperties;
import com.dundunjigi.be.infra.ai.AiProperties;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.storage.StorageProperties;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkerChecksTest {

    private static final Set<String> REG = Set.of("meal.analyze");

    private static QueueProperties queue(int threads, int lease, String types) {
        return new QueueProperties(1.0, 3, 30, lease, threads, types);
    }

    private static AiProperties ai(double timeout) {
        return new AiProperties("http://ai", timeout, "");
    }

    private static StorageProperties storage(String type) {
        return new StorageProperties(type, "http://x/media");
    }

    private static DbProperties db(int pool, int overflow) {
        return new DbProperties("h:5432/d", "u", "p", pool, overflow);
    }

    @Test
    void threads_below_one_fail() {
        assertThatThrownBy(() -> WorkerChecks.verify(queue(0, 120, "meal.analyze"), ai(45.0), storage("local"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("QUEUE_WORKER_THREADS(0) 는 1 이상, DB_POOL_SIZE + DB_MAX_OVERFLOW(15) 이하여야 한다");
    }

    @Test
    void thread_count_must_fit_the_connection_pool() {
        assertThatThrownBy(() -> WorkerChecks.verify(queue(16, 120, "meal.analyze"), ai(45.0), storage("local"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUEUE_WORKER_THREADS(16)");
        assertThatCode(() -> WorkerChecks.verify(queue(15, 120, "meal.analyze"), ai(45.0), storage("local"), db(5, 10), REG))
                .doesNotThrowAnyException();
    }

    @Test
    void lease_must_outlast_the_ai_timeout() {
        assertThatThrownBy(() -> WorkerChecks.verify(queue(4, 45, "meal.analyze"), ai(45.0), storage("local"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("QUEUE_LEASE_SEC(45) 는 AI_TIMEOUT_SEC(45.0) 보다 커야 한다");
        assertThatCode(() -> WorkerChecks.verify(queue(4, 46, "meal.analyze"), ai(45.0), storage("local"), db(5, 10), REG))
                .doesNotThrowAnyException();
    }

    @Test
    void empty_java_task_types_fail() {
        assertThatThrownBy(() -> WorkerChecks.verify(queue(4, 120, " , "), ai(45.0), storage("local"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JAVA_TASK_TYPES 가 비었다 — Java 워커가 집을 작업이 없다");
    }

    @Test
    void every_java_task_type_needs_a_registered_job() {
        assertThatThrownBy(() -> WorkerChecks.verify(
                        queue(4, 120, "meal.analyze,feedback.meal"), ai(45.0), storage("local"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("feedback.meal");
    }

    @Test
    void s3_storage_is_not_supported_yet() {
        assertThatThrownBy(() -> WorkerChecks.verify(queue(4, 120, "meal.analyze"), ai(45.0), storage("s3"), db(5, 10), REG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("STORAGE_TYPE=s3 는 Java 에서 아직 지원하지 않는다 (M3b)");
    }
}
