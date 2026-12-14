package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;

/** Quality 의 영양소별 가중치. 합이 1 이다. 세 축을 합치는 가중치가 아니다 (축은 합치지 않는다). */
public record QualityWeights(BigDecimal protein, BigDecimal fiber, BigDecimal sodium) {}
