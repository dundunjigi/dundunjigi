package com.dundunjigi.be.service.meal;

import java.util.List;

/** schemas.meal.MealListResponse — GET /meals 응답 전체. */
public record MealList(List<MealListItem> items, String nextCursor, boolean hasMore) {}
