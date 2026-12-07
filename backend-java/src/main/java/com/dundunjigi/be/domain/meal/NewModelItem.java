package com.dundunjigi.be.domain.meal;

import java.math.BigDecimal;

/**
 * AI 가 인식한 음식 1건 — {@code meal_items} 의 {@code source=MODEL} 행 (Python {@code crud.meal.add_model_item}).
 *
 * @param amountG g 으로 옮길 수 없으면 null
 * @param foodRefId 공공 DB 에 걸리지 않았으면 null
 * @param rawAiResultJson {@code raw_ai_result} 에 들어갈 JSON 텍스트
 */
public record NewModelItem(String originalFoodName, String displayName, BigDecimal amount, String unit,
                           BigDecimal amountG, BigDecimal confidence, String foodRefId, String rawAiResultJson) {}
