package com.dundunjigi.be.service.nutrition;

import com.dundunjigi.be.domain.food.NutritionInfo;

/** 공공 DB 에 붙은 결과. {@code nutrition} 은 환산이 가능했을 때만 채워진다(아니면 null). */
public record NutritionMatch(String foodRefId, NutritionInfo nutrition) {}
