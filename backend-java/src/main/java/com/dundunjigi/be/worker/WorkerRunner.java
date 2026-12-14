package com.dundunjigi.be.worker;

import com.dundunjigi.be.core.config.DbProperties;
import com.dundunjigi.be.infra.ai.AiProperties;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.storage.StorageProperties;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * worker 프로파일의 진입점 — Python {@code worker_main.py}. HTTP 를 듣지 않고 폴링 스레드 N 개를 돌린다.
 *
 * <p>종료 순서: SIGTERM 은 멈춤 신호만 주고(진행 중 작업은 끝까지 간다) 스레드가 다 끝나면 컨텍스트를 닫는다.
 * Spring 자체 종료 훅은 끈다({@code application-worker.yml}) — DataSource 가 먼저 닫히면 진행 중 작업의 complete 가 실패한다.
 */
@Component
@Profile("worker")
public class WorkerRunner implements ApplicationRunner, ExitCodeGenerator {

    private static final Logger log = LoggerFactory.getLogger("worker");

    private final WorkerLoop loop;
    private final JobRegistry jobs;
    private final QueueProperties queue;
    private final AiProperties ai;
    private final StorageProperties storage;
    private final DbProperties db;
    private final ApplicationContext context;
    private final boolean autostart;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final CountDownLatch finished = new CountDownLatch(1);
    private volatile int exitCode = 0;

    public WorkerRunner(
            WorkerLoop loop,
            JobRegistry jobs,
            QueueProperties queue,
            AiProperties ai,
            StorageProperties storage,
            DbProperties db,
            ApplicationContext context,
            @Value("${worker.autostart:true}") boolean autostart) {
        this.loop = loop;
        this.jobs = jobs;
        this.queue = queue;
        this.ai = ai;
        this.storage = storage;
        this.db = db;
        this.context = context;
        this.autostart = autostart;
    }

    @Override
    public void run(ApplicationArguments args) {
        WorkerChecks.verify(queue, ai, storage, db, jobs.types());
        if (!autostart) {
            return; // 테스트 전용 — 검사만 하고 돌아온다
        }
        Set<String> types = queue.javaTaskTypeSet();
        log.info("워커 스레드 {}개로 시작한다. 집는 작업 타입: {}", queue.workerThreads(), String.join(", ", types));
        // SIGTERM: 멈춤 신호만 주고, 진행 중 작업이 끝날 때까지 JVM 종료를 붙든다 (compose stop_grace_period 안).
        // 훅이 바로 돌아오면 JVM 이 작업 도중에 내려간다. grace 를 넘기면 SIGKILL → lease 만료로 회수된다.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("종료 신호를 받았다. 현재 작업을 마치고 멈춘다.");
            stop();
            try {
                finished.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "worker-stop"));
        int code;
        try {
            exitCode = runThreads(() -> loop.run(types, running::get));
            // 정상 종료든 스레드 죽음이든 프로세스를 끝낸다 — compose restart 가 다시 띄운다
            code = SpringApplication.exit((ConfigurableApplicationContext) context, () -> exitCode);
        } finally {
            stop();
            finished.countDown();
        }
        System.exit(code);
    }

    /** 폴링 루프를 스레드 N 개로 돌리고 전부 끝날 때까지 기다린다. 정상 0, 하나라도 죽으면 1 (나머지도 멈춘다). */
    int runThreads(Runnable body) {
        AtomicBoolean crashed = new AtomicBoolean(false);
        List<Thread> threads = IntStream.rangeClosed(1, queue.workerThreads())
                .mapToObj(n -> new Thread(() -> {
                    try {
                        body.run();
                    } catch (Throwable t) {
                        // 예외 메시지에는 SQL 값이 실릴 수 있다 — 클래스명만 남긴다. 스택은 Error(OOM 등)일 때만.
                        if (t instanceof Error) {
                            log.error("워커 스레드가 죽었다. 나머지도 멈춘다. ({})", t.getClass().getSimpleName(), t);
                        } else {
                            log.error("워커 스레드가 죽었다. 나머지도 멈춘다. ({})", t.getClass().getSimpleName());
                        }
                        crashed.set(true);
                        stop();
                    }
                }, "worker-" + n))
                .toList();
        threads.forEach(Thread::start);
        for (Thread t : threads) {
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stop();
            }
        }
        return crashed.get() ? 1 : 0;
    }

    public void stop() {
        running.set(false);
    }

    boolean isRunning() {
        return running.get();
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
