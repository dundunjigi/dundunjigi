package com.dundunjigi.be.service.meal;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * 영양정보를 고칠 항목. 정본 Python {@code NutritionTarget} — 다만 엔티티 대신 id 만 들고 나간다. 반영
 * ({@code setItemNutrition})은 두 번째 트랜잭션에서 다시 읽는다. {@code amountG} 는 공공 DB 환산에 쓸 resolved_amount 의 g 값.
 */
public record NutritionTarget(UUID mealId, UUID itemId, BigDecimal amountG) {}
