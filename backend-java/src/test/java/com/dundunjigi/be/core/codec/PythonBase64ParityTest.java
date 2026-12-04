package com.dundunjigi.be.core.codec;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
 * {@link PythonBase64} 가 테스트 이미지 Python 3.12 의 {@code base64.urlsafe_b64encode} · {@code urlsafe_b64decode(s.encode())}
 * 와 같은지 본다 ({@code src/test/resources/python/base64_cases.py}). Python 의 출력은 녹화한 것을 읽는다
 * ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class PythonBase64ParityTest {

    private static final JsonMapper JSON = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
    private static final HexFormat HEX = HexFormat.of();

    static final List<String> DECODE = new ArrayList<>(List.of(
            "", "YQ==", "YWI=", "YWJj", "YQ", "YWI", "YQ=", "YQ===", "YWI==", "YWJj=", "YWJj==", "=YWJj", "==",
            "Y", "YWJjZ", "Y=", "Y==", "YWJjZ===", "Y!Q==", "Y Q = =", "YQ==\n", "한YQ==", "YQ한==",
            "-_-_", "+/+/", "-_+/", "_-/+", "YQ==YWJj", "YWI=YWJj", "YQ=YWJj", "YQ=a=", "YQ=!=", "Y=Q==", "YWJj=YQ==",
            "MjAyNi0wOS0yM1QxMjozMDowMCswOTowMHxhYmM=", "\ud800YQ==", "YQ\u0000==", "😀YWJj", "...."));
    static final List<String> ENCODE = new ArrayList<>(List.of("", "00", "ff", "fbff", "fbffbf", "000000", "3e3f"));

    static Map<String, List<JsonNode>> python;

    @BeforeAll
    static void runPython() {
        Random r = new Random(64);
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_+/====!. \n한";
        for (int i = 0; i < 300; i++) {
            if (i % 2 == 0) {
                StringBuilder s = new StringBuilder();
                int len = r.nextInt(14);
                for (int k = 0; k < len; k++) {
                    s.append(alphabet.charAt(r.nextInt(alphabet.length())));
                }
                DECODE.add(s.toString());
            } else {
                byte[] b = new byte[r.nextInt(12)];
                r.nextBytes(b);
                ENCODE.add(HEX.formatHex(b));
                // 정상 왕복 사례 — JDK 인코더로 만든 정상 문자열 (패딩 유무를 섞는다)
                Base64.Encoder enc = r.nextBoolean() ? Base64.getUrlEncoder() : Base64.getUrlEncoder().withoutPadding();
                DECODE.add(enc.encodeToString(b));
            }
        }
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("decode", DECODE);
        in.put("encode", ENCODE);
        String payload = JSON.writeValueAsString(in);
        JsonNode out = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> JSON.readTree(PythonScript.run("python/base64_cases.py", payload)));
        python = new LinkedHashMap<>();
        for (String k : List.of("decode", "encode")) {
            List<JsonNode> rows = new ArrayList<>();
            out.get(k).forEach(rows::add);
            python.put(k, rows);
        }
    }

    @Test
    void pythonAnsweredEveryCase() {
        assertThat(python.get("decode")).hasSize(DECODE.size());
        assertThat(python.get("encode")).hasSize(ENCODE.size());
    }

    @Test
    void decodeMatchesPython() {
        SoftAssertions soft = new SoftAssertions();
        for (int i = 0; i < DECODE.size(); i++) {
            String s = DECODE.get(i);
            JsonNode py = python.get("decode").get(i);
            Optional<byte[]> java = PythonBase64.urlsafeDecode(s);
            soft.assertThat(java.map(HEX::formatHex).orElse(null))
                    .as("decode %d %s", i, JSON.writeValueAsString(s))
                    .isEqualTo(py.isNull() ? null : py.asString());
        }
        soft.assertAll();
        System.out.printf("base64 parity: %d decode cases (%d rejected by Python), %d encode cases%n", DECODE.size(),
                python.get("decode").stream().filter(JsonNode::isNull).count(), ENCODE.size());
    }

    @Test
    void encodeMatchesPython() {
        SoftAssertions soft = new SoftAssertions();
        for (int i = 0; i < ENCODE.size(); i++) {
            soft.assertThat(PythonBase64.urlsafeEncode(HEX.parseHex(ENCODE.get(i))))
                    .as("encode %d %s", i, ENCODE.get(i))
                    .isEqualTo(python.get("encode").get(i).asString());
        }
        soft.assertAll();
    }
}
