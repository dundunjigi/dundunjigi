package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;

/** 한 끼 목표. 응답 {@code nutrients[].target} 의 반올림 전 값이다. 체중을 모르면 {@code proteinG} 가 null — 목표를 지어내지 않는다. */
public record MealTargets(BigDecimal proteinG, BigDecimal fiberG, BigDecimal sodiumMg) {}
