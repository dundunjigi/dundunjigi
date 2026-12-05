package com.dundunjigi.be.service.home;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.medication.DrugName;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** GET /home 응답. 정본 backend/app/schemas/home.py. */
public record HomeView(LocalDate date, Medication medication, Stomach stomach, Today today) {

    public record Medication(DrugName drugName, double doseMg, int doseCount, MedicationStage stage,
                             LocalDate nextDoseDate, int daysUntilNextDose, boolean doseChangeScheduled) {}

    /** @param sourceMealAt KST ISO 문자열 */
    public record Stomach(int satietyPct, UUID sourceMealId, String sourceMealAt, int minutesSinceMeal,
                          String feedbackSummary) {}

    public record Meal(UUID mealId, MealType mealType, String eatenAt, String displayName, String thumbnailUrl,
                       MealScores scores, boolean skipped) {}

    public record Today(int recordedCount, List<Meal> meals, List<MealType> missingMealTypes) {}
}
