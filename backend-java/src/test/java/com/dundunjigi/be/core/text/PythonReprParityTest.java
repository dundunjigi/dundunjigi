package com.dundunjigi.be.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link PythonRepr} 가 테스트 이미지 Python 3.12 의 {@code repr(json.loads(text))} · {@code str(...)} 과 같은지 본다
 * ({@code src/test/resources/python/repr_cases.py}). 사례는 JSON 텍스트다 — Java 는 Jackson, Python 은 json.loads 로 읽는다.
 * Python 의 출력은 녹화한 것을 읽는다 ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class PythonReprParityTest {

    /** 사례 · 결과를 주고받는 바깥 JSON. 비 ASCII 는 \\uXXXX 로 내보내 고아 서로게이트도 그대로 건넨다. */
    private static final JsonMapper WIRE = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
    /** 사례 텍스트를 읽는 쪽 — json.loads 처럼 NaN · Infinity 리터럴을 받는다. */
    private static final JsonMapper LENIENT = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();
    /** 무작위 문자열을 JSON 텍스트로 만들 때 — 제어 문자만 이스케이프하고 나머지는 날글자로 둔다. */
    private static final JsonMapper RAW = JsonMapper.builder().build();

    static final List<String> FIXED = List.of(
            "\"abc\"", "\"it's\"", "\"\\\"q\\\"\"", "\"a'b\\\"c\"", "\"\\\\\"", "\"\\n\\t\\r\"",
            "\"\\u0000\\u001f\\u007f\"", "\" \"", "\"\u200b\"", "\"한글\"", "\"😀\"", "\"\\ud800\"",
            "\"\\udc00x\\ud83d\"", "\"\\ud83d\\ude00\"", "\"\u00a0\u00ad\u0085\u2028\u3000\ue000\"", "\"'\\\"'\"",
            "1", "-0", "1.0", "1e16", "1e-7", "0.1", "123456789012345678901234567890", "1.5e300", "true", "false",
            "null", "[]", "[1,\"a\",null]", "{}", "{\"a\":1,\"b\":[true]}", "{\"it's\":[{\"x\":\"\\n\"}],\"k\":-0.0}",
            "NaN", "Infinity", "-Infinity", "[NaN,-Infinity]", "1e400", "-1e400", "5e-324", "2e23", "1e22", "1e-5",
            "0.0001", "1e15", "9999999999999998.0", "1e16", "-0.0", "100", "1E2", "0.30000000000000004",
            "1.7976931348623157e308", "2.2250738585072014e-308", "123456.789e3", "-12.5e-10", "4.35", "2.675",
            "{\"a\":1,\"a\":2}", "\"\\t\"");

    static final List<String> CASES = new ArrayList<>(FIXED);
    static List<JsonNode> python;

    @BeforeAll
    static void runPython() {
        Random r = new Random(20261203L);
        for (int i = 0; i < 300; i++) {
            StringBuilder s = new StringBuilder();
            int len = 1 + r.nextInt(6);
            for (int k = 0; k < len; k++) {
                int cp;
                do {
                    cp = r.nextInt(0x110000);
                } while (cp >= 0xD800 && cp <= 0xDFFF);
                s.appendCodePoint(cp);
            }
            CASES.add(RAW.writeValueAsString(s.toString()));
        }
        for (int i = 0; i < 200; i++) {
            double d = Double.longBitsToDouble(r.nextLong());
            if (Double.isFinite(d)) {
                CASES.add(Double.toString(d));
            }
        }
        String payload = WIRE.writeValueAsString(CASES);
        JsonNode out = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> WIRE.readTree(PythonScript.run("python/repr_cases.py", payload)));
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
        for (int i = 0; i < CASES.size(); i++) {
            String text = CASES.get(i);
            JsonNode v = LENIENT.readTree(text);
            JsonNode py = python.get(i);
            String label = "case %d %s".formatted(i, WIRE.writeValueAsString(text));
            soft.assertThat(PythonRepr.repr(v)).as(label + " repr").isEqualTo(py.get("repr").asString());
            soft.assertThat(PythonRepr.str(v)).as(label + " str").isEqualTo(py.get("str").asString());
        }
        soft.assertAll();
        System.out.printf("repr parity: %d cases%n", CASES.size());
    }
}
