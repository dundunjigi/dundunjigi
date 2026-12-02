package com.dundunjigi.be.service.nutrition;

/** 영양성분. 정본 backend/app/schemas/nutrition.py {@code NutritionInfo}. 값이 없으면 null(0 이 아니다). */
public record NutritionInfo(Double kcal, Double proteinG, Double fatG, Double carbG, Double fiberG, Double sodiumMg) {}
