package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;

/** 하루 기준. 끼니 목표는 {@link RuleEngine#mealTargets} 가 ÷ 3 으로 만든다. 나트륨은 목표가 아니라 <b>한도</b>다. */
public record DailyTargets(BigDecimal proteinGPerKg, BigDecimal fiberG, BigDecimal sodiumMg) {}
