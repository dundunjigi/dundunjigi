package com.dundunjigi.be.infra.queue;

import java.util.Map;
import java.util.UUID;

/**
 * 빌려 온 작업의 내용.
 *
 * @param attempts 이번 시도 <b>이전까지</b> 집힌 횟수. 첫 시도 때는 0 이다.
 */
public record ClaimedTask(UUID id, String type, Map<String, Object> payload, int attempts) {}
