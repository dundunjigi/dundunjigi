package com.dundunjigi.be.service.home;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class HomeServiceTest {

    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-03-01T18:00:00+09:00");

    @Test
    void minutesSinceMealIsFlooredAndNeverNegative() {
        assertThat(HomeService.minutesSince(OffsetDateTime.parse("2026-03-01T12:39:01+09:00"), NOW)).isEqualTo(320);
        assertThat(HomeService.minutesSince(OffsetDateTime.parse("2026-03-01T08:59:00Z"), NOW)).isEqualTo(1);
        assertThat(HomeService.minutesSince(NOW, NOW)).isZero();
        assertThat(HomeService.minutesSince(NOW.plusMinutes(5), NOW)).isZero();
    }
}
