package com.dundunjigi.be.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Python {@code app/tests/test_rule_engine.py} 를 옮긴 것. 밴드는 spec 「6. 단계별 기준」 의 MAINTENANCE · REDUCED. */
class RuleEngineTest {

    private static final QuantityBand MAINTENANCE_BAND = new QuantityBand(d("60"), d("85"), 2, 2);
    private static final QuantityBand REDUCED_BAND = new QuantityBand(d("65"), d("90"), 2, 4);
    private static final DailyTargets ON_DRUG_DAILY = new DailyTargets(d("1.2"), d("25"), d("2300"));
    private static final MealTargets TARGETS_70KG = RuleEngine.mealTargets(ON_DRUG_DAILY, d("70"));

    private static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    // ── Quantity ─────────────────────────────────────────────

    @Test
    void ratioIsPercentOfUsualMeal() {
        assertThat(RuleEngine.intakeRatioPct(d("525"), d("700"))).isEqualByComparingTo("75");
    }

    @ParameterizedTest
    @CsvSource(value = {"null,700", "500,null", "500,0", "500,-1"}, nullValues = "null")
    void ratioIsNullWithoutUsableInputs(String meal, String baseline) {
        assertThat(RuleEngine.intakeRatioPct(d(meal), d(baseline))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"60", "71.4", "85"})
    void insideBandIsFullScore(String ratio) {
        assertThat(RuleEngine.scoreQuantity(d(ratio), MAINTENANCE_BAND)).isEqualTo(100);
    }

    @Test
    void outsideBandFallsByRatioToBandEdge() {
        assertThat(RuleEngine.scoreQuantity(d("100"), MAINTENANCE_BAND)).isEqualTo(72); // (85/100)^2
        assertThat(RuleEngine.scoreQuantity(d("45"), MAINTENANCE_BAND)).isEqualTo(56);  // (45/60)^2
    }

    @Test
    void strictSideFallsFaster() {
        assertThat(RuleEngine.scoreQuantity(d("100"), REDUCED_BAND)).isEqualTo(66); // (90/100)^4
        assertThat(RuleEngine.scoreQuantity(d("100"), MAINTENANCE_BAND)).isEqualTo(72);
    }

    @Test
    void farOutsideBandKeepsFallingWithoutHittingZero() {
        assertThat(RuleEngine.scoreQuantity(d("170"), MAINTENANCE_BAND)).isEqualTo(25);
        assertThat(RuleEngine.scoreQuantity(d("255"), MAINTENANCE_BAND)).isEqualTo(11);
    }

    /** 문서 3절 표 — 구간 끝 대비 1.2 · 1.5 · 2 · 3배. */
    @ParameterizedTest
    @CsvSource({"102,69,48", "127.5,44,20", "170,25,6", "255,11,1"})
    void docTableForOverSide(String ratio, int k2, int k4) {
        assertThat(RuleEngine.scoreQuantity(d(ratio), new QuantityBand(d("60"), d("85"), 2, 2))).isEqualTo(k2);
        assertThat(RuleEngine.scoreQuantity(d(ratio), new QuantityBand(d("60"), d("85"), 2, 4))).isEqualTo(k4);
    }

    @Test
    void nothingEatenIsZero() {
        assertThat(RuleEngine.scoreQuantity(d("0"), MAINTENANCE_BAND)).isZero();
    }

    @Test
    void quantityIsNullWithoutRatio() {
        assertThat(RuleEngine.scoreQuantity(null, MAINTENANCE_BAND)).isNull();
    }

    // ── Quality ──────────────────────────────────────────────

    @Test
    void mealTargetsDivideDailyByThree() {
        MealTargets t = RuleEngine.mealTargets(ON_DRUG_DAILY, d("70"));
        assertThat(t.proteinG()).isEqualByComparingTo("28");
        assertThat(t.fiberG()).isEqualByComparingTo("8.333333333333333333333333333");
        assertThat(t.sodiumMg()).isEqualByComparingTo("766.6666666666666666666666667");
    }

    @ParameterizedTest
    @CsvSource(value = {"null", "0"}, nullValues = "null")
    void noProteinTargetWithoutWeight(String weight) {
        assertThat(RuleEngine.mealTargets(ON_DRUG_DAILY, d(weight)).proteinG()).isNull();
    }

    @Test
    void qualityIsWeightedTowardProtein() {
        assertThat(RuleEngine.scoreQuality(d("14"), d("4"), d("500"), TARGETS_70KG)).isEqualTo(65);
    }

    @Test
    void proteinWeighsMost() {
        assertThat(RuleEngine.scoreQuality(d("0"), d("100"), d("0"), TARGETS_70KG)).isEqualTo(50);
        assertThat(RuleEngine.scoreQuality(d("100"), d("0"), d("0"), TARGETS_70KG)).isEqualTo(80);
    }

    @Test
    void recommendedNutrientsCapAtTarget() {
        assertThat(RuleEngine.scoreQuality(d("100"), d("100"), d("0"), TARGETS_70KG)).isEqualTo(100);
    }

    @ParameterizedTest
    @CsvSource({"1.5,79", "2,72", "3,67"})
    void sodiumOverLimitFallsBySquaredRatio(String times, int expected) {
        BigDecimal sodium = TARGETS_70KG.sodiumMg().multiply(d(times), RuleEngine.MC);
        assertThat(RuleEngine.scoreQuality(d("28"), null, sodium, TARGETS_70KG)).isEqualTo(expected);
    }

    @Test
    void missingFiberOrSodiumIsDroppedNotZeroed() {
        assertThat(RuleEngine.scoreQuality(d("14"), null, d("500"), TARGETS_70KG)).isEqualTo(69);
        assertThat(RuleEngine.scoreQuality(d("14"), null, null, TARGETS_70KG)).isEqualTo(50);
    }

    /** 점수 반올림은 Python to_integral_value 와 같은 HALF_EVEN 이다 — 64.5 → 64, 65.5 → 66. */
    @Test
    void scoreRoundsHalfToEven() {
        assertThat(RuleEngine.scoreQuality(d("18.06"), null, null, TARGETS_70KG)).isEqualTo(64);
        assertThat(RuleEngine.scoreQuality(d("18.34"), null, null, TARGETS_70KG)).isEqualTo(66);
    }

    @Test
    void qualityIsNullWithoutProtein() {
        assertThat(RuleEngine.scoreQuality(null, d("4"), d("500"), TARGETS_70KG)).isNull();
        MealTargets noWeight = new MealTargets(null, d("8"), d("766"));
        assertThat(RuleEngine.scoreQuality(d("14"), d("4"), d("500"), noWeight)).isNull();
    }

    // ── Satiety ──────────────────────────────────────────────

    @ParameterizedTest
    @CsvSource(value = {"68,68", "0,0", "100,100", "-5,0", "130,100", "null,null"}, nullValues = "null")
    void satietyIsUserValueClamped(Integer pct, Integer expected) {
        assertThat(RuleEngine.scoreSatiety(pct)).isEqualTo(expected);
    }

    // ── evaluate ─────────────────────────────────────────────

    @Test
    void evaluateScoresThreeAxesSeparately() {
        StageProfile profile = new StageProfile(MAINTENANCE_BAND, ON_DRUG_DAILY);
        Scores scores = RuleEngine.evaluate(profile,
                new MealInput(68, d("500"), d("700"), d("14"), d("4"), d("500"), d("70")));
        assertThat(scores).isEqualTo(new Scores(100, 65, 68));
    }
}
