package com.dundunjigi.be.service.dashboard;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** GET /dashboard 응답. 정본 backend/app/schemas/dashboard.py. */
public record DashboardView(Period period, List<SeriesPoint> series, MealScores averages,
                            Map<MealType, MealScores> byMealType, List<MonthlyAverage> monthlyAverages,
                            List<WeightPoint> weightSeries, List<StageChange> stageChanges) {

    /** @param from period=all 이면 null */
    public record Period(String type, LocalDate from, LocalDate to) {}

    public record SeriesPoint(LocalDate date, MedicationStage stage, Integer quantity, Integer quality,
                              Integer satiety) {}

    public record MonthlyAverage(String month, Integer quantity, Integer quality, Integer satiety) {}

    public record WeightPoint(LocalDate date, double weightKg) {}

    public record StageChange(LocalDate date, MedicationStage from, MedicationStage to) {}
}
