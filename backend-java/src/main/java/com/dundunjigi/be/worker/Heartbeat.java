package com.dundunjigi.be.worker;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 워커가 살아 있다는 신호 — 파일 mtime. 컨테이너 healthcheck 가 이 파일의 나이를 본다.
 *
 * <p>스레드가 여럿이라 스레드별 마지막 박동을 두고, 파일에는 <b>가장 오래된</b> 박동을 쓴다.
 * 한 스레드가 멈추면 나머지가 뛰어도 파일이 낡아 간다.
 */
@Component
public class Heartbeat {

    private static final Logger log = LoggerFactory.getLogger(Heartbeat.class);

    private final Path file;
    private final Map<Thread, Long> last = new ConcurrentHashMap<>();

    @Autowired
    public Heartbeat() {
        this(Path.of(System.getProperty("java.io.tmpdir"), "worker-heartbeat"));
    }

    public Heartbeat(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    public void beat() {
        last.put(Thread.currentThread(), System.currentTimeMillis());
        long oldest = Collections.min(last.values());
        try {
            if (Files.notExists(file)) {
                try {
                    Files.createFile(file);
                } catch (FileAlreadyExistsException ignored) {
                    // 다른 스레드가 방금 만들었다 — 스레드들이 동시에 첫 박동을 한다
                }
            }
            Files.setLastModifiedTime(file, FileTime.fromMillis(oldest));
        } catch (IOException | RuntimeException e) {
            log.warn("heartbeat 파일을 갱신하지 못했다. ({})", e.getClass().getSimpleName());
        }
    }

    /** 이 스레드가 끝났다 — 더는 박동을 기다리지 않는다. */
    public void forget() {
        last.remove(Thread.currentThread());
    }
}
