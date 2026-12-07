package com.dundunjigi.be.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.NutrientState;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ScoreDisplayTest {

    @Test
    void ratioRoundsHalfUpToTwoPlaces() {
        assertThat(ScoreDisplay.roundedRatio(new BigDecimal("71.425"))).isEqualByComparingTo("71.43");
        assertThat(ScoreDisplay.roundedRatio(new BigDecimal("71.435"))).isEqualByComparingTo("71.44");
        assertThat(ScoreDisplay.roundedRatio(null)).isNull();
    }

    @Test
    void shownTargetRoundsHalfUpToOnePlace() {
        assertThat(ScoreDisplay.shownTarget(new BigDecimal("8.333333"))).isEqualByComparingTo("8.3");
        assertThat(ScoreDisplay.shownTarget(new BigDecimal("0.25"))).isEqualByComparingTo("0.3");
        assertThat(ScoreDisplay.shownTarget(null)).isNull();
    }

    /** 화면에 8.3 / 8.3 으로 보이면 SHORT 가 아니다 — 반올림한 목표와 비교한다. */
    @Test
    void stateComparesWithShownTarget() {
        BigDecimal shown = ScoreDisplay.shownTarget(new BigDecimal("8.333333"));
        assertThat(ScoreDisplay.nutrientState(new BigDecimal("8.3"), shown, false)).isEqualTo(NutrientState.OK);
        assertThat(ScoreDisplay.nutrientState(new BigDecimal("8.2"), shown, false)).isEqualTo(NutrientState.SHORT);
    }

    @Test
    void limitIsOverOnlyAboveTarget() {
        BigDecimal limit = new BigDecimal("766.7");
        assertThat(ScoreDisplay.nutrientState(new BigDecimal("766.7"), limit, true)).isEqualTo(NutrientState.OK);
        assertThat(ScoreDisplay.nutrientState(new BigDecimal("766.8"), limit, true)).isEqualTo(NutrientState.OVER);
        assertThat(ScoreDisplay.nutrientState(BigDecimal.ZERO, limit, true)).isEqualTo(NutrientState.OK);
    }

    @Test
    void stateIsNullWithoutEitherValue() {
        assertThat(ScoreDisplay.nutrientState(null, BigDecimal.ONE, false)).isNull();
        assertThat(ScoreDisplay.nutrientState(BigDecimal.ONE, null, true)).isNull();
    }
}
