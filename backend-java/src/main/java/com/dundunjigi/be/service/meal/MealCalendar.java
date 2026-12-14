package com.dundunjigi.be.service.meal;

import java.util.List;

/** schemas.meal.MealCalendarResponse — GET /meals/calendar 응답. {@code month} 는 요청 값 그대로다. */
public record MealCalendar(String month, List<CalendarDay> days, CalendarSummary summary) {}
