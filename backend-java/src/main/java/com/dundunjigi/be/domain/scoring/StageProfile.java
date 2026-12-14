package com.dundunjigi.be.domain.scoring;

/** 한 투약 단계의 채점 기준선 전부. */
public record StageProfile(QuantityBand quantity, DailyTargets daily) {}
