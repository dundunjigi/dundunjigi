package com.dundunjigi.be.service.meal;

import java.math.BigDecimal;

/** 사용자가 직접 적은 영양성분 — 섭취량 기준 총량이라 환산하지 않는다. 모르는 칸은 null. 정본 schemas/nutrition.py. */
public record ManualNutrition(BigDecimal kcal, BigDecimal proteinG, BigDecimal fatG, BigDecimal carbG,
                              BigDecimal fiberG, BigDecimal sodiumMg) {}
