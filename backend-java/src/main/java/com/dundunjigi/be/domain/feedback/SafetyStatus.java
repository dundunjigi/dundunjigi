package com.dundunjigi.be.domain.feedback;

public enum SafetyStatus {
    SAFE,
    BLOCKED,
    REVIEW_REQUIRED;

    /** AI 응답의 값. 모르는 값이면 예외 — 메시지에 값을 넣지 않는다(AI 글자가 큐의 last_error 에 남는다). */
    public static SafetyStatus fromAi(Object value) {
        for (SafetyStatus candidate : values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Invalid AI safetyStatus");
    }
}
