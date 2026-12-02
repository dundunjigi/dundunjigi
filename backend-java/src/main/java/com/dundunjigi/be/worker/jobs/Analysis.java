package com.dundunjigi.be.worker.jobs;

import java.util.List;

/**
 * 검증을 마친 AI 응답 (Python {@code _Analysis}).
 *
 * @param safetyStatus 로그에만 쓴다 — 식사 상태 판단에 쓰지 않는다. 원래 값은 각 항목의 raw 에 남는다
 */
public record Analysis(String safetyStatus, List<Recognized> items) {}
