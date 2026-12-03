package com.dundunjigi.be.repository;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * infra.queue.enqueue — {@code task_queue} 에 INSERT 만 한다. 나머지 칸(status · attempts · next_run_at …)은 DB 기본값이다.
 * 커밋은 부르는 쪽(service 의 {@code @Transactional})이 한다. task_queue 는 meals FK 가 없어 JPA flush 순서와 무관하다.
 */
@org.springframework.stereotype.Repository
public class TaskEnqueueRepository {

    /** 전역 매퍼 설정(strict enum 등)과 무관하게, 키 순서를 넣은 그대로 직렬화한다. */
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;

    public TaskEnqueueRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void enqueue(String type, Map<String, Object> payload) {
        jdbc.update("insert into task_queue (id, type, payload) values (?, ?, ?::jsonb)",
                UUID.randomUUID(), type, JSON.writeValueAsString(payload));
    }
}
