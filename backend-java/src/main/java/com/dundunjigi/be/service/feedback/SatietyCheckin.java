package com.dundunjigi.be.service.feedback;

import java.util.UUID;

public record SatietyCheckin(UUID checkinId, UUID mealId, int checkinOffsetHours, int satietyPct,
                             Integer hungerReturnMinutes) {}
