package com.dundunjigi.be.domain.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class InsightPeriodTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 1);

    @Test
    void mapsTheThreePeriods() {
        InsightPeriod week = InsightPeriod.of("7d").orElseThrow();
        InsightPeriod month = InsightPeriod.of("28d").orElseThrow();
        InsightPeriod all = InsightPeriod.of("all").orElseThrow();
        assertThat(week.type()).isEqualTo(FeedbackPeriodType.WEEKLY);
        assertThat(week.from(TODAY)).isEqualTo(LocalDate.of(2026, 2, 23));
        assertThat(month.type()).isEqualTo(FeedbackPeriodType.MONTHLY);
        assertThat(month.from(TODAY)).isEqualTo(LocalDate.of(2026, 2, 2));
        assertThat(all.type()).isEqualTo(FeedbackPeriodType.ALL);
        assertThat(all.from(TODAY)).isNull();
        assertThat(InsightPeriod.of("7D")).isEmpty();
        assertThat(InsightPeriod.of(null)).isEmpty();
    }
}
