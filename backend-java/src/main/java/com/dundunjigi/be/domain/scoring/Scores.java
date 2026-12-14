package com.dundunjigi.be.domain.scoring;

/**
 * 응답의 {@code scores}. 0~100 정수이고 근거가 없으면 null.
 * <b>합치지 않는다</b> — {@code total_score} 도 축별 가중치도 없다.
 */
public record Scores(Integer quantity, Integer quality, Integer satiety) {}
