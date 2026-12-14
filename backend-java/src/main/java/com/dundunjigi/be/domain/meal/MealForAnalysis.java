package com.dundunjigi.be.domain.meal;

import java.util.UUID;

/** 분석 작업이 보는 식사 상태. 엔티티가 아니라 값이다 — AI 를 부르는 동안 커넥션 · 세션을 쥐지 않는다. */
public record MealForAnalysis(UUID id, MealStatus status, boolean deleted, boolean recalculation) {

    /** 지운 식사 · 분석 중이 아닌 식사 · 사용자가 고친 뒤 재계산 대기인 식사 (Python {@code _should_skip}). */
    public boolean shouldSkip() {
        return deleted || status != MealStatus.ANALYZING || recalculation;
    }
}
