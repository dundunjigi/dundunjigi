package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;

/**
 * 평소 대비 섭취 비율(%)의 적정 구간 [lo, hi] 과 구간 밖 감점 지수 k. <b>k 가 클수록 엄격하다.</b>
 * 부족 쪽과 초과 쪽을 나눈 건 단계마다 위험한 방향이 달라서다.
 */
public record QuantityBand(BigDecimal lo, BigDecimal hi, int kUnder, int kOver) {}
