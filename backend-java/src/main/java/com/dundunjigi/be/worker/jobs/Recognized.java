package com.dundunjigi.be.worker.jobs;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 검증을 마친 인식 항목 1건 (Python {@code _Recognized}). DB 에 쓰기 전에 응답 전체를 이 모양으로 옮겨 둔다.
 *
 * @param raw {@code raw_ai_result} — {@code {"modelVersion", "safetyStatus", "item": 원본 항목}}
 */
public record Recognized(String name, BigDecimal amount, String unit, BigDecimal confidence, String foodRefId,
                         Map<String, Object> raw) {}
