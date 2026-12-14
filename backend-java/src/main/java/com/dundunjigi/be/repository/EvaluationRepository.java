package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.scoring.Scores;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 식사별 평가와 채점용 공공 DB 영양 합계. 정본 backend/app/crud/evaluation.py. */
@Repository
public class EvaluationRepository {

    private final JdbcTemplate jdbc;

    public EvaluationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StoredEvaluation(UUID id, MedicationStage stage, BigDecimal quantityScore, BigDecimal qualityScore,
                                   BigDecimal satietyScore, BigDecimal intakeRatioPct, OffsetDateTime computedAt) {}

    public Optional<StoredEvaluation> findByMeal(UUID mealId) {
        return jdbc.query("""
                select id, stage_at_evaluation, quantity_score, quality_score, satiety_score, intake_ratio_pct,
                       computed_at
                from qqs_evaluations
                where meal_id = ?
                """, (rs, row) -> new StoredEvaluation(rs.getObject("id", UUID.class),
                MedicationStage.valueOf(rs.getString("stage_at_evaluation")),
                rs.getBigDecimal("quantity_score"), rs.getBigDecimal("quality_score"),
                rs.getBigDecimal("satiety_score"), rs.getBigDecimal("intake_ratio_pct"),
                rs.getObject("computed_at", OffsetDateTime.class)), mealId).stream().findFirst();
    }

    /** 재확정 시 id와 최초 computed_at을 보존한다. */
    public void upsert(UUID mealId, MedicationStage stage, Scores scores, BigDecimal intakeRatio) {
        jdbc.update("""
                insert into qqs_evaluations
                    (id, meal_id, stage_at_evaluation, quantity_score, quality_score, satiety_score, intake_ratio_pct)
                values (?, ?, cast(? as medication_stage), ?, ?, ?, ?)
                on conflict (meal_id) do update set
                    stage_at_evaluation = excluded.stage_at_evaluation,
                    quantity_score = excluded.quantity_score,
                    quality_score = excluded.quality_score,
                    satiety_score = excluded.satiety_score,
                    intake_ratio_pct = excluded.intake_ratio_pct
                """, UUID.randomUUID(), mealId, stage.name(), scores.quantity(), scores.quality(), scores.satiety(),
                intakeRatio);
    }

    public record NutrientTotals(BigDecimal kcal, BigDecimal proteinG, BigDecimal fiberG, BigDecimal sodiumMg,
                                 int counted, int unmatched, int noAmount, int kcalMissing,
                                 int proteinKnown, int fiberKnown, int sodiumKnown) {
        public BigDecimal usableKcal() { return kcalMissing == 0 ? kcal : null; }
        public BigDecimal usableProteinG() { return proteinKnown > 0 ? proteinG : null; }
        public BigDecimal usableFiberG() { return fiberKnown > 0 ? fiberG : null; }
        public BigDecimal usableSodiumMg() { return sodiumKnown > 0 ? sodiumMg : null; }
    }

    /**
     * 확인된 양이 g으로 환산되지 않으면 추정값으로 되돌리지 않는다.
     * 성분별로 실제로 값을 아는 항목을 세고, 열량이 빠진 항목이 있으면 열량 점수를 비운다.
     */
    public NutrientTotals sumNutrients(UUID mealId) {
        return jdbc.queryForObject("""
                with amounts as (
                    select case when i.confirmed_amount is not null then i.confirmed_amount_g
                                else i.estimated_amount_g end as amount,
                           f.calories, f.protein_g, f.fiber_g, f.sodium_mg, f.serving_size,
                           i.food_ref_id is not null and f.serving_size is not null
                               and f.serving_size > 0 and f.serving_size <> 'NaN'::numeric as has_nutrition
                    from meal_items i
                    left join food_refs f on f.id = i.food_ref_id
                    where i.meal_id = ?
                ), inputs as (
                    select *, has_nutrition and amount is not null as usable from amounts
                )
                select sum(cast(calories * amount / serving_size as numeric(12, 3)))
                           filter (where usable) as kcal,
                       sum(cast(coalesce(protein_g, 0) * amount / serving_size as numeric(12, 3)))
                           filter (where usable) as protein,
                       sum(cast(coalesce(fiber_g, 0) * amount / serving_size as numeric(12, 3)))
                           filter (where usable) as fiber,
                       sum(cast(coalesce(sodium_mg, 0) * amount / serving_size as numeric(12, 3)))
                           filter (where usable) as sodium,
                       count(*) filter (where usable) as counted,
                       count(*) filter (where not has_nutrition) as unmatched,
                       count(*) filter (where has_nutrition and amount is null) as no_amount,
                       count(*) filter (where usable and calories is null) as kcal_missing,
                       count(*) filter (where usable and protein_g is not null) as protein_known,
                       count(*) filter (where usable and fiber_g is not null) as fiber_known,
                       count(*) filter (where usable and sodium_mg is not null) as sodium_known
                from inputs
                """, (rs, row) -> new NutrientTotals(rs.getBigDecimal("kcal"), rs.getBigDecimal("protein"),
                rs.getBigDecimal("fiber"), rs.getBigDecimal("sodium"), rs.getInt("counted"), rs.getInt("unmatched"),
                rs.getInt("no_amount"), rs.getInt("kcal_missing"), rs.getInt("protein_known"),
                rs.getInt("fiber_known"), rs.getInt("sodium_known")), mealId);
    }
}
