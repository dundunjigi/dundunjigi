package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link MealCursor} 가 테스트 이미지의 실제 {@code backend/app/services/meal.py::encode_cursor · decode_cursor} 와
 * 같은지 본다 ({@code src/test/resources/python/meal_cursor_cases.py}). 받느냐 · 거절하느냐와 읽은 값까지 비교한다.
 * Python 의 출력은 녹화한 것을 읽는다 ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class MealCursorParityTest {

    private static final JsonMapper JSON = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();
    private static final String ID = "0f8e2c1a-3b4d-4e5f-8a9b-0c1d2e3f4a5b";
    private static final String HEX = "0f8e2c1a3b4d4e5f8a9b0c1d2e3f4a5b";

    static final List<String> DECODE = new ArrayList<>();
    static final List<String[]> ENCODE = List.of(
            new String[] {"2026-09-23T03:30:00+00:00", ID},
            new String[] {"2026-09-23T03:30:00.123456+00:00", ID},
            new String[] {"2026-09-23T03:30:00.000001+00:00", "00000000-0000-0000-0000-000000000000"},
            new String[] {"0001-01-01T00:00:00+00:00", "ffffffff-ffff-ffff-ffff-ffffffffffff"});

    static JsonNode python;

    static String b64(String raw) {
        return Base64.getUrlEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static {
        // 원문(시각|uuid) 을 바꿔 가며 base64 로 감싼 것
        List<String> raws = List.of(
                "2026-09-23T03:30:00+00:00|" + ID,
                "2026-09-23T03:30:00.123456+00:00|" + ID,
                "2026-09-23T12:30:00+09:00|" + ID,
                "2026-09-23T03:30:00|" + ID, // naive
                "2026-09-23|" + ID, // 날짜만
                "2026-09-23T03:30:00Z|" + ID,
                "2026-09-23 03:30|" + ID,
                "20260923T033000|" + ID,
                "2026-W39-3T03:30|" + ID,
                "2026-09-23T03:30:00+05:30:15.5|" + ID,
                "2026-02-30T00:00:00|" + ID,
                "2026-09-23T24:00:00|" + ID,
                "２０２６-09-23T03:30:00|" + ID, // 전각 숫자 — fromisoformat 은 ASCII 만
                "garbage|" + ID,
                "|" + ID,
                "2026-09-23T03:30:00+00:00|",
                "2026-09-23T03:30:00+00:00",
                "2026-09-23T03:30:00+00:00||" + ID,
                "2026-09-23T03:30:00+00:00|" + ID + "|",
                "2026-09-23T03:30:00+00:00|" + ID.toUpperCase(),
                "2026-09-23T03:30:00+00:00|" + HEX,
                "2026-09-23T03:30:00+00:00|{" + ID + "}",
                "2026-09-23T03:30:00+00:00|{{" + HEX + "}",
                "2026-09-23T03:30:00+00:00|urn:uuid:" + ID,
                "2026-09-23T03:30:00+00:00|uuid:urn:" + HEX,
                "2026-09-23T03:30:00+00:00|0f-8e-2c-1a3b4d4e5f8a9b0c1d2e3f4a5b",
                "2026-09-23T03:30:00+00:00|" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|" + HEX + "0",
                "2026-09-23T03:30:00+00:00|g" + HEX.substring(1),
                // int(hex, 16) 가 받는 모양 — 길이 32 를 채운다
                "2026-09-23T03:30:00+00:00|+" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00| " + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|" + HEX.substring(1) + " ",
                "2026-09-23T03:30:00+00:00|\t" + HEX.substring(2) + "\n",
                "2026-09-23T03:30:00+00:00| " + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|　" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|\u001c" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|0f8e_2c1a" + HEX.substring(9),
                "2026-09-23T03:30:00+00:00|0f8e__c1a" + HEX.substring(9),
                "2026-09-23T03:30:00+00:00|_" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|" + HEX.substring(1) + "_",
                "2026-09-23T03:30:00+00:00|0x" + HEX.substring(2),
                "2026-09-23T03:30:00+00:00|0X_" + HEX.substring(3),
                "2026-09-23T03:30:00+00:00|+0x" + HEX.substring(3),
                "2026-09-23T03:30:00+00:00| 0x" + HEX.substring(3),
                "2026-09-23T03:30:00+00:00|0x" + HEX.substring(2, 31) + "_",
                "2026-09-23T03:30:00+00:00|0x__" + HEX.substring(4),
                "2026-09-23T03:30:00+00:00|٠" + HEX.substring(1), // 아라비아-인도 숫자 0
                "2026-09-23T03:30:00+00:00|０" + HEX.substring(1), // 전각 0
                "2026-09-23T03:30:00+00:00|ａ" + HEX.substring(1), // 전각 a
                "2026-09-23T03:30:00+00:00|𝟎" + HEX.substring(1), // 수학 굵은 0 (BMP 밖)
                "2026-09-23T03:30:00+00:00|\u0000" + HEX.substring(1),
                "2026-09-23T03:30:00+00:00|+ " + HEX.substring(2),
                "2026-09-23T03:30:00+00:00|++" + HEX.substring(2),
                "2026-09-23T03:30:00+00:00|{" + HEX.substring(0, 30) + "}_1",
                "한글|" + ID,
                "");
        raws.forEach(r -> DECODE.add(b64(r)));
        // base64 자체 · UTF-8 자체가 깨진 것
        DECODE.addAll(List.of("!!!", "YQ", "Y", "", "====",
                b64("2026-09-23T03:30:00+00:00|" + ID).replace("=", ""),
                "  " + b64("2026-09-23T03:30:00|" + ID) + "!!",
                "MjAyNi0wOS0yM1QwMzozMDowMC4xMjM0NTYrMDA6MDB8MGY4ZTJjMWEtM2I0ZC00ZTVmLThhOWItMGMxZDJlM2Y0YTVi",
                "MjAyNi0wOS0yM1QwMzozMDowMHwwZjhlMmMxYS0zYjRkLTRlNWYtOGE5Yi0wYzFkMmUzZjRhNWI=",
                Base64.getUrlEncoder().encodeToString(new byte[] {(byte) 0xff, '|', 'a'}),
                Base64.getUrlEncoder().encodeToString(new byte[] {(byte) 0xed, (byte) 0xa0, (byte) 0x80}),
                "\ud800" + b64("2026-09-23T03:30:00|" + ID)));
    }

    @BeforeAll
    static void runPython() {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("decode", DECODE);
        in.put("encode", ENCODE);
        String payload = JSON.writeValueAsString(in);
        python = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> JSON.readTree(PythonScript.run("python/meal_cursor_cases.py", payload)));
    }

    @Test
    void decodeMatchesPython() {
        assertThat(python.get("decode")).hasSize(DECODE.size());
        SoftAssertions soft = new SoftAssertions();
        for (int i = 0; i < DECODE.size(); i++) {
            String cursor = DECODE.get(i);
            JsonNode expected = python.get("decode").get(i);
            String actual;
            try {
                MealCursor.Cursor c = MealCursor.decode(cursor);
                actual = "[\"" + c.eatenAt().isoformat() + "\",\"" + c.id() + "\"]";
            } catch (IllegalArgumentException e) {
                soft.assertThat(e).hasMessage("잘못된 cursor 입니다.");
                actual = "null";
            }
            soft.assertThat(actual).as("cursor %s", cursor).isEqualTo(expected.toString());
        }
        soft.assertAll();
    }

    @Test
    void encodeMatchesPython() {
        assertThat(python.get("encode")).hasSize(ENCODE.size());
        for (int i = 0; i < ENCODE.size(); i++) {
            String[] c = ENCODE.get(i);
            assertThat(MealCursor.encode(OffsetDateTime.parse(c[0]), UUID.fromString(c[1])))
                    .isEqualTo(python.get("encode").get(i).asString());
        }
    }
}
