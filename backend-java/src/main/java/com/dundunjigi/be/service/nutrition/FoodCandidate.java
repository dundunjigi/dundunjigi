package com.dundunjigi.be.service.nutrition;

import com.dundunjigi.be.domain.food.NutritionInfo;

/**
 * 후보 한 건. 정본 backend/app/schemas/nutrition.py {@code FoodCandidate}.
 *
 * <p>⚠️ {@code nutrition} 은 {@code servingSizeG} 기준량의 값이다 — 먹은 양으로 환산하지 않는다.
 * {@code name} 은 공공 DB 이름 그대로(밑줄을 공백으로 바꾸지 않는다).
 */
public record FoodCandidate(String foodRefId, String name, Double servingSizeG, NutritionInfo nutrition) {}
