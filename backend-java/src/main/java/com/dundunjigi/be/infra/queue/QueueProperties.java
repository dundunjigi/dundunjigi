package com.dundunjigi.be.infra.queue;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 작업 큐 설정. 기본값은 Python {@code QueueSettings} 와 같다.
 *
 * @param javaTaskTypes Java 워커가 맡는 작업 타입(쉼표 목록). Python 워커는 이 타입을 집지 않는다.
 */
@Validated
@ConfigurationProperties("queue")
public record QueueProperties(
        @Positive double pollIntervalSec,
        @Min(1) int maxAttempts,
        @Min(1) int backoffBaseSec,
        @Min(1) int leaseSec,
        @Min(1) int workerThreads,
        String javaTaskTypes) {

    /** 공백은 떼고 빈 항목은 버린다. Python {@code java_task_types} 와 같은 규칙이다. */
    public Set<String> javaTaskTypeSet() {
        Set<String> out = new LinkedHashSet<>();
        for (String t : (javaTaskTypes == null ? "" : javaTaskTypes).split(",")) {
            if (!t.strip().isEmpty()) {
                out.add(t.strip());
            }
        }
        return out;
    }
}
