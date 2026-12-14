package com.dundunjigi.be.service.medication;

import java.util.List;

/** GET /medications/dose-events — {@code { "events": [...] }}, 오래된 순. 기록이 없으면 빈 목록 (404 아님). */
public record DoseEventsView(List<DoseEventView> events) {}
