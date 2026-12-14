package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class HeartbeatTest {

    /** 워커 스레드들은 기동 직후 동시에 첫 박동을 한다 — 파일을 서로 만들려다 생기는 충돌은 경고가 아니다. */
    @Test
    void concurrentFirstBeatsDoNotWarn(@TempDir Path tmp) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(Heartbeat.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (int round = 0; round < 50; round++) {
                Heartbeat hb = new Heartbeat(tmp.resolve("worker-heartbeat-" + round));
                int n = 8;
                CyclicBarrier start = new CyclicBarrier(n);
                List<Thread> threads = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    Thread t = new Thread(() -> {
                        try {
                            start.await();
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                        hb.beat();
                    });
                    t.start();
                    threads.add(t);
                }
                for (Thread t : threads) {
                    t.join();
                }
                assertThat(Files.exists(hb.file())).isTrue();
            }
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).isEmpty();
    }
}
