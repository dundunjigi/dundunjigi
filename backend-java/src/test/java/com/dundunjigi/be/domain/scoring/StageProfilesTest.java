package com.dundunjigi.be.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.ScoreAxis;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Python {@code app/tests/test_stage_profile.py} 를 옮긴 것. 표를 바꾸면 docs/be-qqs-scoring-rule.md 도 같이 바꾼다. */
class StageProfilesTest {

    @ParameterizedTest
    @EnumSource(MedicationStage.class)
    void everyStageHasProfileAndEmphasis(MedicationStage stage) {
        assertThat(StageProfiles.profileFor(stage)).isNotNull();
        assertThat(StageProfiles.emphasisFor(stage)).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "PRE_DOSE,85,105,2,2",
        "INITIAL,70,100,4,2",
        "TITRATION,60,90,4,2",
        "MAINTENANCE,60,85,2,2",
        "REDUCED,65,90,2,4",
    })
    void quantityBandsMatchSpec(MedicationStage stage, String lo, String hi, int kUnder, int kOver) {
        QuantityBand band = StageProfiles.profileFor(stage).quantity();
        assertThat(band.lo()).isEqualByComparingTo(lo);
        assertThat(band.hi()).isEqualByComparingTo(hi);
        assertThat(band.kUnder()).isEqualTo(kUnder);
        assertThat(band.kOver()).isEqualTo(kOver);
    }

    @Test
    void proteinIsKdriBeforeDoseAndAdvisoryFloorOnDrug() {
        for (MedicationStage stage : MedicationStage.values()) {
            String expected = stage == MedicationStage.PRE_DOSE ? "0.91" : "1.2";
            assertThat(StageProfiles.profileFor(stage).daily().proteinGPerKg()).isEqualByComparingTo(expected);
        }
    }

    @Test
    void fiberIsLowerOnlyInInitial() {
        for (MedicationStage stage : MedicationStage.values()) {
            // INITIAL 은 Python Decimal("25") * 2 / 3 과 같은 28자리 값
            String expected = stage == MedicationStage.INITIAL ? "16.66666666666666666666666667" : "25";
            assertThat(StageProfiles.profileFor(stage).daily().fiberG()).isEqualByComparingTo(expected);
        }
    }

    @Test
    void sodiumLimitIsTheSameEverywhere() {
        for (MedicationStage stage : MedicationStage.values()) {
            assertThat(StageProfiles.profileFor(stage).daily().sodiumMg()).isEqualByComparingTo("2300");
        }
    }

    @Test
    void maintenanceAndReducedDiffer() {
        assertThat(StageProfiles.profileFor(MedicationStage.MAINTENANCE))
                .isNotEqualTo(StageProfiles.profileFor(MedicationStage.REDUCED));
    }

    @Test
    void maintenanceEmphasisMatchesSpecExample() {
        assertThat(StageProfiles.emphasisFor(MedicationStage.MAINTENANCE))
                .containsExactly(ScoreAxis.SATIETY, ScoreAxis.QUALITY);
    }
}
