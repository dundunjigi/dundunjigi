package com.dundunjigi.be.service.userstate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** 규칙은 UserStatesContractTest 로 Python 과 맞춘 것. 여기서는 고정 시계로 경계를 본다. */
class RecordedAtParserTest {

    static final Clock NOW = Clock.fixed(Instant.parse("2026-11-20T00:00:00Z"), ZoneOffset.UTC);
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final JsonNodeFactory F = JsonNodeFactory.instance;

    static OffsetDateTime parse(String s) {
        return RecordedAtParser.parse(F.stringNode(s), NOW);
    }

    static Instant instant(String s) {
        return parse(s).toInstant();
    }

    @Test
    void null_and_missing_mean_absent() {
        assertThat(RecordedAtParser.parse(null, NOW)).isNull();
        assertThat(RecordedAtParser.parse(F.nullNode(), NOW)).isNull();
    }

    @Test
    void z_and_offsets() {
        assertThat(instant("2026-11-19T09:00:00Z")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        assertThat(instant("2026-11-19T18:00:00+09:00")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        assertThat(instant("2026-11-19T18:00:00+0900")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        assertThat(instant("2026-11-19T09:00:00-00:00")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        // ZoneOffset 범위(±18:00)를 넘어도 Python 처럼 받는다
        assertThat(instant("2026-11-19T19:00:00+19:00")).isEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
    }

    @Test
    void separators_case_and_optional_seconds() {
        assertThat(instant("2026-11-19 18:00:00+09:00")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        assertThat(instant("2026-11-19t09:00:00z")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
        assertThat(instant("2026-11-19T09:00Z")).isEqualTo(Instant.parse("2026-11-19T09:00:00Z"));
    }

    @Test
    void fraction_is_truncated_to_micros() {
        assertThat(instant("2026-11-19T09:00:00.12Z")).isEqualTo(Instant.parse("2026-11-19T09:00:00.120Z"));
        assertThat(instant("2026-11-19T09:00:00,5Z")).isEqualTo(Instant.parse("2026-11-19T09:00:00.5Z"));
        assertThat(instant("2026-11-19T09:00:00.9999999Z")).isEqualTo(Instant.parse("2026-11-19T09:00:00.999999Z"));
    }

    @Test
    void epoch_seconds_and_millis() {
        assertThat(RecordedAtParser.parse(F.numberNode(1763596800L), NOW).toInstant())
                .isEqualTo(Instant.parse("2025-11-20T00:00:00Z"));
        assertThat(RecordedAtParser.parse(JSON.readTree("1763596800.5"), NOW).toInstant())
                .isEqualTo(Instant.parse("2025-11-20T00:00:00.5Z"));
        assertThat(RecordedAtParser.parse(F.numberNode(1763596800000L), NOW).toInstant())
                .isEqualTo(Instant.parse("2025-11-20T00:00:00Z"));
        assertThat(instant("1763596800")).isEqualTo(Instant.parse("2025-11-20T00:00:00Z"));
        assertThat(instant("1763596800.")).isEqualTo(Instant.parse("2025-11-20T00:00:00Z"));
        assertThat(instant(".5")).isEqualTo(Instant.parse("1970-01-01T00:00:00.5Z"));
        assertThat(RecordedAtParser.parse(F.numberNode(-1), NOW).toInstant()).isEqualTo(Instant.parse("1969-12-31T23:59:59Z"));
    }

    @Test
    void future_tolerance_is_one_minute() {
        assertThat(parse("2026-11-20T00:00:30Z")).isNotNull();
        assertThat(parse("2026-11-20T00:01:00Z")).isNotNull();
        assertThatThrownBy(() -> parse("2026-11-20T00:01:00.000001Z")).isInstanceOf(RequestValidationError.class);
        assertThatThrownBy(() -> parse("2026-11-20T00:06:00Z")).isInstanceOf(RequestValidationError.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "2026-11-19T09:00:00", "2026-11-19", "2026-11-19T09+09:00", "2026-11-19T09:00:00+09",
        "2026-11-19T24:00:00Z", "2026-02-30T09:00:00Z", "2026-11-19T09:00:60Z", "2026-11-19T09:00:00+24:00",
        "2026-11-19T09:00:00+09:60", "20261119T090000Z", " 2026-11-19T09:00:00Z", "", "not-a-date",
        "0000-01-01T00:00:00Z", "0000-12-31T20:00:00-09:00", "0001-01-01T00:00:00+09:00", ".", "1.2.3",
    })
    void rejected_strings(String s) {
        assertThatThrownBy(() -> parse(s)).isInstanceOf(RequestValidationError.class);
    }

    @Test
    void non_finite_numbers_are_rejected_not_500() {
        assertThatThrownBy(() -> RecordedAtParser.parse(JSON.readTree("1e400"), NOW)).isInstanceOf(RequestValidationError.class);
        assertThatThrownBy(() -> RecordedAtParser.parse(JSON.readTree("-1e400"), NOW)).isInstanceOf(RequestValidationError.class);
        assertThatThrownBy(() -> RecordedAtParser.parse(F.numberNode(Double.NaN), NOW)).isInstanceOf(RequestValidationError.class);
    }

    @Test
    void non_string_non_number_is_rejected() {
        assertThatThrownBy(() -> RecordedAtParser.parse(F.booleanNode(true), NOW)).isInstanceOf(RequestValidationError.class);
        assertThatThrownBy(() -> RecordedAtParser.parse(F.objectNode(), NOW)).isInstanceOf(RequestValidationError.class);
    }
}
