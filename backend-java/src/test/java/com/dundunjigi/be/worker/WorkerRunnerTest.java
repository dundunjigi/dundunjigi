package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.core.config.DbProperties;
import com.dundunjigi.be.infra.ai.AiProperties;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.storage.StorageProperties;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class WorkerRunnerTest {

    private static WorkerRunner runner(int threads) {
        return new WorkerRunner(
                null,
                new JobRegistry(List.of()),
                new QueueProperties(1.0, 3, 30, 120, threads, "meal.analyze"),
                new AiProperties("http://ai", 45.0, ""),
                new StorageProperties("local", "http://x", "var/media", null, "ap-northeast-2", 3600),
                new DbProperties("h:5432/d", "u", "p", 5, 10),
                null,
                false);
    }

    @Test
    void threads_wait_on_ai_at_the_same_time() throws Exception {
        WorkerRunner runner = runner(3);
        CountDownLatch allIn = new CountDownLatch(3);
        AtomicBoolean together = new AtomicBoolean(false);
        Thread host = new Thread(() -> runner.runThreads(() -> {
            allIn.countDown();
            try {
                together.set(allIn.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        host.start();
        host.join(10_000);
        assertThat(host.isAlive()).isFalse();
        assertThat(together).isTrue();
    }

    @Test
    void request_stop_ends_every_thread() throws Exception {
        WorkerRunner runner = runner(3);
        CountDownLatch started = new CountDownLatch(3);
        AtomicInteger code = new AtomicInteger(-1);
        Thread host = new Thread(() -> code.set(runner.runThreads(() -> {
            started.countDown();
            while (runner.isRunning()) {
                Thread.onSpinWait();
            }
        })));
        host.start();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        runner.stop();
        host.join(5_000);
        assertThat(host.isAlive()).isFalse();
        assertThat(code.get()).isZero();
    }

    @Test
    void a_dead_thread_stops_the_rest_and_reports_failure() throws Exception {
        WorkerRunner runner = runner(3);
        AtomicBoolean first = new AtomicBoolean(true);
        AtomicInteger code = new AtomicInteger(-1);
        Thread host = new Thread(() -> code.set(runner.runThreads(() -> {
            if (first.getAndSet(false)) {
                throw new Error("boom");
            }
            while (runner.isRunning()) {
                Thread.onSpinWait();
            }
        })));
        host.start();
        host.join(5_000);
        assertThat(host.isAlive()).isFalse();
        assertThat(code.get()).isEqualTo(1);
    }
}
