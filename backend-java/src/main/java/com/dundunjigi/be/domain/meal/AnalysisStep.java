package com.dundunjigi.be.domain.meal;

/** 분석 진행 단계 하나. Python {@code schemas.meal.AnalysisStep} — JSON {@code {"key","state"}}. */
public record AnalysisStep(String key, String state) {}
