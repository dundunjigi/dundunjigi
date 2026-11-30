package com.dundunjigi.be.core.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class PythonTimeTest {

    @Test
    void kst_iso_omits_zero_micros_and_pads_to_six() {
        assertThat(PythonTime.kstIso(OffsetDateTime.parse("2026-11-30T07:00:00Z")))
                .isEqualTo("2026-11-30T16:00:00+09:00");
        assertThat(PythonTime.kstIso(OffsetDateTime.parse("2026-11-30T07:00:00.12Z")))
                .isEqualTo("2026-11-30T16:00:00.120000+09:00");
    }

    @Test
    void pydantic_iso_uses_z_for_utc() {
        assertThat(PythonTime.pydanticIso(OffsetDateTime.parse("2026-11-30T07:00:00.5Z")))
                .isEqualTo("2026-11-30T07:00:00.500000Z");
        assertThat(PythonTime.pydanticIso(OffsetDateTime.parse("2026-11-30T07:00:00Z")))
                .isEqualTo("2026-11-30T07:00:00Z");
    }

    @Test
    void pydantic_iso_keeps_non_utc_offset() {
        assertThat(PythonTime.pydanticIso(OffsetDateTime.parse("2026-11-30T16:00:00+09:00")))
                .isEqualTo("2026-11-30T16:00:00+09:00");
    }
}
