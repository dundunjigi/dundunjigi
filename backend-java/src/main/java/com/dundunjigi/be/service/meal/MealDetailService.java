package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.Meal;
import com.dundunjigi.be.domain.meal.MealItem;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.repository.EvaluationRepository;
import com.dundunjigi.be.repository.MealItemRepository;
import com.dundunjigi.be.repository.MealRepository;
import com.dundunjigi.be.repository.MedicationSnapshotRepository;
import com.dundunjigi.be.repository.SatietyLogRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MealDetailService {
    private final MealRepository meals;
    private final MealItemRepository items;
    private final MedicationSnapshotRepository snapshots;
    private final SatietyLogRepository satietyLogs;
    private final EvaluationRepository evaluations;
    private final FileStorage storage;

    public MealDetailService(MealRepository meals, MealItemRepository items, MedicationSnapshotRepository snapshots,
                             SatietyLogRepository satietyLogs, EvaluationRepository evaluations, FileStorage storage) {
        this.meals = meals;
        this.items = items;
        this.snapshots = snapshots;
        this.satietyLogs = satietyLogs;
        this.evaluations = evaluations;
        this.storage = storage;
    }

    public record Nutrient(String code, String label, BigDecimal current, BigDecimal target, String unit, String state) {}
    public record Satiety(Integer beforePct, Integer afterPct, List<Void> checkins, Integer hungerReturnMinutes) {}
    public record Detail(Meal meal, MedicationStage stage, String eatenAt, String imageUrl, List<MealItem> items,
                         MealScores scores, List<Nutrient> nutrients, Satiety satiety) {}

    @Transactional(readOnly = true)
    public Detail find(UUID userId, UUID mealId) {
        Meal meal = meals.findOwned(userId, mealId).orElseThrow(() -> new MealNotFoundException(mealId));
        MedicationStage stage = snapshots.findById(meal.getMedicationSnapshotId()).orElseThrow().getStage();
        MealScores scores = null;
        List<Nutrient> nutrients = List.of();
        Satiety satiety = null;
        if (meal.isSkipped()) {
            scores = new MealScores(null, null, null);
        } else if (meal.getStatus() == MealStatus.EVALUATED) {
            scores = evaluations.findByMeal(mealId)
                    .map(e -> MealScores.ofEvaluation(e.quantityScore(), e.qualityScore(), e.satietyScore()))
                    .orElse(null);
            var totals = evaluations.sumNutrients(mealId);
            nutrients = List.of(
                    new Nutrient("PROTEIN", "단백질", totals.usableProteinG(), null, "g", null),
                    new Nutrient("FIBER", "식이섬유", totals.usableFiberG(), null, "g", null),
                    new Nutrient("SODIUM", "나트륨", totals.usableSodiumMg(), null, "mg", null));
            satiety = satietyLogs.findByMealId(mealId)
                    .map(log -> new Satiety(log.getSatietyBefore(), log.getSatietyAfter(), List.of(),
                            log.getHungerReturnMinutes()))
                    .orElse(null);
        }
        String image = meal.getImageKey();
        return new Detail(meal, stage, PythonTime.kstIso(meal.getEatenAt()),
                image == null ? null : storage.clientUrl(image), items.findByMealId(mealId), scores, nutrients, satiety);
    }
}
