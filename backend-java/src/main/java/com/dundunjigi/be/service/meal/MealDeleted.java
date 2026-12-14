package com.dundunjigi.be.service.meal;

import java.util.List;
import java.util.UUID;

public record MealDeleted(UUID mealId, String deletedAt, List<UUID> affectedInsights) {}
