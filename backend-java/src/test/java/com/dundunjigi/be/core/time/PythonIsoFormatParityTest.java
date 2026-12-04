package com.dundunjigi.be.core.time;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link PythonIsoFormat#parse} 가 테스트 이미지 Python 3.12 의 {@code datetime.fromisoformat}(C 구현)과 같은 입력을 받고
 * 같은 값을 내는지 본다 ({@code src/test/resources/python/isoformat_cases.py}). Python 의 출력은 녹화한 것을 읽는다
 * ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class PythonIsoFormatParityTest {

    private static final JsonMapper JSON = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
    private static final long MAX_JAVA_OFFSET_US = 18L * 3600 * 1_000_000;

    static final List<String> FIXED = List.of(
            "2026-09-23T12:30:00+09:00", "2026-09-23T12:30:00Z", "2026-09-23T12:30:00", "2026-09-23",
            "2026-09-23 12:30:00+09:00", "2026-09-23x12:30:00+09:00", "20260923T123000+0900", "2026-W39-3T12:30+09:00",
            "2026-09-23T12+09:00", "2026-09-23T1230+09:00", "2026-09-23T12:30:00.5+09:00",
            "2026-09-23T12:30:00,123456+09:00", "2026-09-23T12:30:00.1234567+09:00", "2026-09-23T12:30:00+09",
            "2026-09-23T12:30:00+09:00:30", "2026-09-23T12:30:00+09:00:30.5", "2026-09-23T24:00:00+09:00",
            "2026-02-30T00:00:00Z", "0000-01-01T00:00:00Z", "9999-12-31T23:59:59.999999-23:59",
            "2026-09-23T12:30:00 +09:00", "", " 2026-09-23", "2026-9-23", "１２",
            // C 구현의 경계 — 바이트 단위 · NUL 종단 · 첫 Z/+/- 기준
            "2026-09-23한12:30:00+09:00", "2026-09-23😀12:30:00+09:00", "2026-09-23\ud80012:30:00+09:00",
            "2026-09-23T12:30:00+09:00\ud800", "2026-09-23T12:30:00Z\u0000", "2026-09-23T12:30:00Zx",
            "2026-09-23T12:30:00:123456", "2026-09-23T123000123", "2026-09-23T12:30:00.1234567a9+09:00",
            "2026-09-23T12:30:00.5x", "2026-09-23T", "2026-W39-", "2026-W39", "2026W39", "2026W393", "2026W3912",
            "2026-W53-1", "2020-W53-7", "9999-W52-6", "9999-W52-5", "0001-W01-1", "2026-W00-1", "2026-W39-8",
            "2026-09-23T12:30:00+00:00:00.5", "2026-09-23T12:30:00-00:00", "2026-09-23T12:30:00+23:59:59.999999",
            "2026-09-23T12:30:00+24:00", "2026-09-23T12:30:00+00:99", "2026-09-23T12:30:00+19:00",
            "2026-09-23T12:30:00-09:00:30.25", "2026-09-23T12:30Z", "2026-09-23T12Z", "2026-09-23T1Z",
            "2026-09-23T12:3", "2026-09-23T12:30:6", "2026-09-23T12:30:00.", "2026-09-23T12:30:00.+09:00",
            "2026-09-23T12:30:00+09:00Z", "2026-09-23T12:30:00Z+09:00", "2026-09-23T12-30", "2026-09-2312:30",
            "2026-09-23TT12:30", "2026-0923", "202609-23", "2024-02-29", "2023-02-29", "2026-09-23T12:60",
            "2026-09-23T12:30:60", "2026-09-23T12:30:00+0900", "2026-09-23T12:30:00+090030", "2026-09-23T12:30:00+090030.5",
            "2026-09-23T12:30:00+09:", "2026-09-23T12:30:00+9", "2026-09-23T12:30:00+", "2026-09-23T12:30:00-",
            "2026-09-23\u000012:30", "1234567");

    static final List<String> CASES = new ArrayList<>(FIXED);
    static List<JsonNode> python;

    @BeforeAll
    static void runPython() {
        Random r = new Random(7);
        for (int i = 0; i < 500; i++) {
            CASES.add(randomCase(r));
        }
        String payload = JSON.writeValueAsString(CASES);
        JsonNode out = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> JSON.readTree(PythonScript.run("python/isoformat_cases.py", payload)));
        python = new ArrayList<>();
        out.forEach(python::add);
    }

    @Test
    void pythonAnsweredEveryCase() {
        assertThat(python).hasSize(CASES.size());
    }

    @Test
    void javaMatchesPythonOnEveryCase() {
        SoftAssertions soft = new SoftAssertions();
        int knownDifferences = 0;
        for (int i = 0; i < CASES.size(); i++) {
            String s = CASES.get(i);
            JsonNode py = python.get(i);
            Optional<PyDateTime> java = PythonIsoFormat.parse(s);
            String label = "case %d %s".formatted(i, JSON.writeValueAsString(s));
            if (py.get("ok").booleanValue() && !py.get("offset_us").isNull()
                    && Math.abs(py.get("offset_us").longValue()) >= MAX_JAVA_OFFSET_US + 1_000_000) {
                // 알려진 차이: Python 은 ±24시간 미만 오프셋을 받지만 java ZoneOffset 은 ±18시간까지다 (PythonIsoFormat Javadoc)
                soft.assertThat(java).as(label + " (known difference: offset > 18h)").isEmpty();
                knownDifferences++;
                continue;
            }
            soft.assertThat(java.isPresent()).as(label + " ok").isEqualTo(py.get("ok").booleanValue());
            if (java.isEmpty() || !py.get("ok").booleanValue()) {
                continue;
            }
            PyDateTime d = java.get();
            soft.assertThat(d.isoformat()).as(label + " iso").isEqualTo(py.get("iso").asString());
            soft.assertThat(d.offset() == null).as(label + " naive").isEqualTo(py.get("naive").booleanValue());
            Long offsetUs = d.offset() == null ? null : d.offset().getTotalSeconds() * 1_000_000L + d.offsetMicros();
            Long pyOffsetUs = py.get("offset_us").isNull() ? null : py.get("offset_us").longValue();
            soft.assertThat(offsetUs).as(label + " offset_us").isEqualTo(pyOffsetUs);
        }
        soft.assertAll();
        System.out.printf("isoformat parity: %d cases, %d accepted by Python, %d known differences%n", CASES.size(),
                python.stream().filter(n -> n.get("ok").booleanValue()).count(), knownDifferences);
    }

    @Test
    void isoformatOfOffsetDateTimeFollowsPythonRules() {
        assertThat(PythonIsoFormat.isoformat(OffsetDateTime.of(2026, 9, 23, 12, 30, 0, 0, ZoneOffset.ofHours(9))))
                .isEqualTo("2026-09-23T12:30:00+09:00");
        assertThat(PythonIsoFormat.isoformat(OffsetDateTime.of(2026, 9, 23, 12, 30, 0, 5_000, ZoneOffset.UTC)))
                .isEqualTo("2026-09-23T12:30:00.000005+00:00");
        assertThat(PythonIsoFormat.isoformat(OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.ofHoursMinutesSeconds(-9, 0, -30))))
                .isEqualTo("0001-01-01T00:00:00-09:00:30");
    }

    @Test
    void toOffsetDateTimeKeepsTheInstant() {
        PyDateTime d = PythonIsoFormat.parse("2026-09-23T12:30:00-09:00:30.25").orElseThrow();
        assertThat(d.toOffsetDateTime().toInstant())
                .isEqualTo(OffsetDateTime.of(2026, 9, 23, 21, 30, 30, 250_000_000, ZoneOffset.UTC).toInstant());
    }

    // ── 무작위 사례 ────────────────────────────────────────

    private static final String[] DATES = {"2026-09-23", "20260923", "2026-W39-3", "2026W393", "2026-W39", "2026W39",
        "2024-02-29", "2023-02-29", "0000-01-01", "9999-12-31", "2026-13-01", "2026-9-23", "2026-09-3", "2026-W53",
        "2020-W53-7", "2026_09_23", "12345678", "2026-W5"};
    private static final String[] SEPS = {"T", " ", "x", "-", "0", "W", "한", "😀", ":", "", "+", "Z"};
    private static final String[] OFFS = {"", "Z", "+09:00", "-05:30", "+0900", "+09", "+9", "+09:00:30",
        "+09:00:30.5", "-23:59", "+24:00", "+00:00", "-00:00", "+19:00", "+09:", "+", "Zx", "+090030.123456789"};

    private static String randomCase(Random r) {
        StringBuilder b = new StringBuilder(DATES[r.nextInt(DATES.length)]);
        if (r.nextInt(6) == 0) {
            return b.toString();
        }
        b.append(SEPS[r.nextInt(SEPS.length)]);
        int parts = 1 + r.nextInt(3);
        boolean colon = r.nextBoolean();
        for (int p = 0; p < parts; p++) {
            if (p > 0 && colon) {
                b.append(':');
            }
            int digits = r.nextInt(8) == 0 ? 1 + r.nextInt(3) : 2;
            for (int k = 0; k < digits; k++) {
                b.append((char) ('0' + (p == 0 ? r.nextInt(3) : r.nextInt(7))));
            }
        }
        if (r.nextInt(3) == 0) {
            b.append(r.nextBoolean() ? '.' : ',');
            int frac = r.nextInt(9);
            for (int k = 0; k < frac; k++) {
                b.append((char) ('0' + r.nextInt(10)));
            }
        }
        b.append(OFFS[r.nextInt(OFFS.length)]);
        if (r.nextInt(20) == 0) {
            b.append(" ");
        }
        return b.toString();
    }
}
