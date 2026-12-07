package com.dundunjigi.be.service.dashboard;

import static com.dundunjigi.be.domain.MedicationStage.INITIAL;
import static com.dundunjigi.be.domain.MedicationStage.MAINTENANCE;
import static com.dundunjigi.be.domain.MedicationStage.TITRATION;
import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.repository.DashboardQueries.StageRow;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class DashboardServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 1);

    @Test
    void periodStartIncludesToday() {
        assertThat(DashboardService.periodStart("7d", TODAY)).isEqualTo(LocalDate.of(2026, 2, 23));
        assertThat(DashboardService.periodStart("28d", TODAY)).isEqualTo(LocalDate.of(2026, 2, 2));
        assertThat(DashboardService.periodStart("all", TODAY)).isNull();
    }

    @Test
    void stageChangesKeepOnlyChangesFromPeriodStartIncludingFutureOnes() {
        List<StageRow> records = List.of(
                new StageRow(INITIAL, TODAY.minusDays(40)),
                new StageRow(TITRATION, TODAY.minusDays(30)),
                new StageRow(TITRATION, TODAY.minusDays(6)),
                new StageRow(MAINTENANCE, TODAY.plusDays(3)));

        assertThat(DashboardService.stageChanges(records, TODAY.minusDays(6)))
                .containsExactly(new DashboardView.StageChange(TODAY.plusDays(3), TITRATION, MAINTENANCE));
        assertThat(DashboardService.stageChanges(records, TODAY.minusDays(30))).hasSize(2);
        assertThat(DashboardService.stageChanges(records, null)).hasSize(2);
        assertThat(DashboardService.stageChanges(List.of(), null)).isEmpty();
    }
}
