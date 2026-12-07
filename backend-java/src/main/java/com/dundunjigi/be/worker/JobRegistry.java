package com.dundunjigi.be.worker;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 작업 타입 → {@link Job}. Python {@code worker/dispatch.py}. */
@Component
public class JobRegistry {

    private final Map<String, Job<?, ?>> byType = new LinkedHashMap<>();

    public JobRegistry(List<Job<?, ?>> jobs) {
        for (Job<?, ?> job : jobs) {
            if (byType.putIfAbsent(job.type(), job) != null) {
                throw new IllegalStateException("작업 타입이 겹친다: " + job.type());
            }
        }
    }

    /** Job 빈이 하나도 없어도 뜬다. */
    @Autowired
    JobRegistry(ObjectProvider<Job<?, ?>> jobs) {
        this(jobs.orderedStream().toList());
    }

    public Job<?, ?> get(String type) {
        Job<?, ?> job = byType.get(type);
        if (job == null) {
            throw new IllegalArgumentException("알 수 없는 작업 타입: " + type);
        }
        return job;
    }

    public Set<String> types() {
        return Set.copyOf(byType.keySet());
    }
}
