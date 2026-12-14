package com.dundunjigi.be.worker.jobs;

import java.util.Map;
import java.util.UUID;

/** {@code load} 가 넘기는 값 (Python {@code _Ctx}). 엔티티를 싣지 않는다 — load 의 트랜잭션은 곧 닫힌다. */
public record AnalyzeMealContext(UUID mealId, Map<String, Object> payload) {}
