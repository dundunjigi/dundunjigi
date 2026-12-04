package com.dundunjigi.be.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link PythonInt} 가 테스트 이미지 Python 3.12 의 {@code int(str)} 와 같은지 본다 ({@code python/int_cases.py}).
 * Python 의 출력은 녹화한 것을 읽는다 ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class PythonIntParityTest {

    private static final JsonMapper WIRE = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();

    static final List<String> FIXED = List.of(
            "5", " 5 ", "+5", "-5", "-0", "007", "0_0_7", "1_0", "1__0", "_1", "1_", "+_1", "-_1", "+", "-", "",
            " ", "5.0", "5.", ".5", "1e2", "0x5", "0b1", "٣", "５", "٣_٣", "٣٤", " 5　",
            " 5", "\u00855", "\u001c5", "\u001f5", "5\u001c", "\u000b5\u000c", "\t5\n", "\r5\r", "5\u0000",
            "᠎5", "​5", "﻿5", "𝟓", "𝟓𝟎", "1".repeat(4300), "1".repeat(4301), "+" + "9".repeat(4300),
            "1_" + "1".repeat(4299), "-12345678901234567890", "5 5", "５_５", " " + "1" + " ", "๓",
            "߃", "²", "½", "Ⅻ", "៣", "1́");

    static final List<String> CASES = new ArrayList<>(FIXED);
    static List<JsonNode> python;

    @BeforeAll
    static void runPython() {
        Random r = new Random(20261203L);
        int[] alphabet = {'0', '1', '9', '_', '+', '-', ' ', '\t', '.', 'e', 'x', 0x0663, 0xff15, 0x3000, 0xa0, 0x85,
            0x1c, 0x2007, 0x202f, 0x1680, 0x1d7d3, 0x0e53, 0xb2};
        for (int i = 0; i < 400; i++) {
            StringBuilder s = new StringBuilder();
            int len = r.nextInt(7);
            for (int k = 0; k < len; k++) {
                s.appendCodePoint(r.nextInt(3) == 0 ? alphabet[r.nextInt(alphabet.length)] : '0' + r.nextInt(10));
            }
            CASES.add(s.toString());
        }
        String payload = WIRE.writeValueAsString(CASES);
        JsonNode out = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> WIRE.readTree(PythonScript.run("python/int_cases.py", payload)));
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
            String s = CASES.get(i);
            JsonNode py = python.get(i);
            String expected = py.isNull() ? null : py.asString();
            String actual = PythonInt.parse(s).map(BigInteger::toString).orElse(null);
            soft.assertThat(actual).as("case %d %s", i, WIRE.writeValueAsString(s)).isEqualTo(expected);
        }
        soft.assertAll();
    }
}
