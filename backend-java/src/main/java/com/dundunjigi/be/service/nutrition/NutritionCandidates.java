package com.dundunjigi.be.service.nutrition;

import java.util.List;

/** {@code GET /nutrition/candidates} 응답. 후보가 없어도 빈 배열이다 — 404 가 아니다(사용자는 직접 입력으로 간다). */
public record NutritionCandidates(List<FoodCandidate> candidates) {}
