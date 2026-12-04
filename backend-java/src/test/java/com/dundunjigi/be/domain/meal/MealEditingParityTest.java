package com.dundunjigi.be.domain.meal;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonScript;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link MealEditing} 이 backend 의 실제 {@code _amount_key} 등과 같은 값을 내는지 본다 ({@code python/meal_editing_cases.py}).
 * Python 의 출력은 녹화한 것을 읽는다 ({@link Recordings#pythonOnly}).
 */
@ExtendWith(RecordingExtension.class)
class MealEditingParityTest {

    /** 키를 정렬해 쓴다 — {@code Map.of} 는 JVM 마다 순서가 달라 녹화의 입력 해시가 흔들린다. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonWriteFeature.ESCAPE_NON_ASCII)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private static final String[] UNITS = {"g", "G", "그램", "ml", "mL", "ML", "밀리리터", "개", " g", "g ", " g ", "",
        " g", "g　", "인분", "\tml\n"};
    private static final String[] AMOUNTS = {"0", "0.00", "2", "2.00", "2.10", "250.00", "999999.99", "0.01", "1E+2",
        "100", "100.50", "0.5"};

    static final List<Map<String, Object>> AMOUNT_CASES = new ArrayList<>();
    static final List<String> SCALE_CASES = new ArrayList<>(List.of("2.005", "2.004", "0.005", "0.004", "0.001", "0",
            "-1", "1E+2", "999999.99", "999999.994", "2.015", "2.025", "0.5", "1.005", "12345678.995", "1E-10", "2.00"));
    static final List<List<Map<String, String>>> FOOD_CASES = new ArrayList<>();
    static JsonNode python;

    @BeforeAll
    static void runPython() {
        for (String u : UNITS) {
            for (String a : AMOUNTS) {
                AMOUNT_CASES.add(amountCase(null, a, u));
                AMOUNT_CASES.add(amountCase(a, a, u));
            }
            AMOUNT_CASES.add(amountCase(null, null, u));
        }
        AMOUNT_CASES.add(amountCase(null, "2", null));
        AMOUNT_CASES.add(amountCase("2.00", "2", null));
        Random r = new Random(11);
        for (int i = 0; i < 300; i++) {
            String amount = r.nextInt(10) == 0 ? null : decimal(r, 2 + r.nextInt(2));
            String g = r.nextInt(3) == 0 ? null : decimal(r, 2);
            AMOUNT_CASES.add(amountCase(g, amount, UNITS[r.nextInt(UNITS.length)]));
            SCALE_CASES.add(decimal(r, r.nextInt(5)));
            List<Map<String, String>> foods = new ArrayList<>();
            for (int k = r.nextInt(4); k >= 0; k--) {
                foods.add(Map.of("name", "음식" + r.nextInt(50), "amount", decimal(r, 2 + r.nextInt(2)),
                        "unit", UNITS[r.nextInt(UNITS.length)].isBlank() ? "g" : UNITS[r.nextInt(UNITS.length)]));
            }
            FOOD_CASES.add(foods);
        }
        FOOD_CASES.add(List.of());
        FOOD_CASES.add(List.of(Map.of("name", "계란말이", "amount", "120.00", "unit", "g"),
                Map.of("name", "바나나", "amount", "100.50", "unit", "g")));
        FOOD_CASES.add(List.of(Map.of("name", "쌀밥", "amount", "1E+2", "unit", "g")));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("amounts", AMOUNT_CASES);
        input.put("scale", SCALE_CASES);
        input.put("foods", FOOD_CASES);
        String payload = JSON.writeValueAsString(input);
        python = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> JSON.readTree(PythonScript.run("python/meal_editing_cases.py", payload)));
    }

    private static Map<String, Object> amountCase(String g, String amount, String unit) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("g", g);
        m.put("amount", amount);
        m.put("unit", unit);
        return m;
    }

    /** 최대 6자리 정수부, scale 자리 소수부 — 스키마(Numeric(8, 2))가 받는 모양. 가끔 지수 표기. */
    private static String decimal(Random r, int scale) {
        BigDecimal v = BigDecimal.valueOf(r.nextInt(100_000_000), scale + (r.nextInt(8) == 0 ? 0 : 0));
        if (r.nextInt(12) == 0) {
            return v.unscaledValue().toString() + "E-" + scale;
        }
        return v.toPlainString();
    }

    private static BigDecimal bd(Object s) { return s == null ? null : new BigDecimal(s.toString()); }

    @Test
    void amountKeysUnitsAndTextsMatchPython() {
        SoftAssertions soft = new SoftAssertions();
        assertThat(python.get("keys")).hasSize(AMOUNT_CASES.size());
        for (int i = 0; i < AMOUNT_CASES.size(); i++) {
            Map<String, Object> c = AMOUNT_CASES.get(i);
            String label = "case %d %s".formatted(i, JSON.writeValueAsString(c));
            BigDecimal g = bd(c.get("g"));
            BigDecimal amount = bd(c.get("amount"));
            String unit = (String) c.get("unit");
            JsonNode k = python.get("keys").get(i);
            AmountKey key = MealEditing.amountKey(g, amount, unit);
            soft.assertThat(key.kind()).as(label + " kind").isEqualTo(k.get(0).asString());
            soft.assertThat(key.value()).as(label + " value").isEqualTo(textOrNull(k.get(1)));
            soft.assertThat(key.unit()).as(label + " unit").isEqualTo(textOrNull(k.get(2)));
            soft.assertThat(MealEditing.canonicalUnit(unit)).as(label + " canonical")
                    .isEqualTo(textOrNull(python.get("units").get(i)));
            // as_text 는 scale 2 · 3 값(이 경로의 실제 입력)만 같다 — 지수 표기 입력은 대상이 아니다
            if (amount != null && amount.scale() >= 0 && amount.scale() <= 3 && !c.get("amount").toString().contains("E")) {
                soft.assertThat(MealEditing.asText(amount)).as(label + " as_text")
                        .isEqualTo(textOrNull(python.get("texts").get(i)));
            }
        }
        soft.assertAll();
    }

    @Test
    void columnScaleMatchesPython() {
        SoftAssertions soft = new SoftAssertions();
        assertThat(python.get("scale")).hasSize(SCALE_CASES.size());
        for (int i = 0; i < SCALE_CASES.size(); i++) {
            String s = SCALE_CASES.get(i);
            String expected = python.get("scale").get(i).asString();
            String actual;
            try {
                actual = MealEditing.toColumnScale(new BigDecimal(s)).toPlainString();
            } catch (IllegalArgumentException e) {
                actual = "error";
            }
            soft.assertThat(actual).as("scale case %d %s".formatted(i, s)).isEqualTo(expected);
        }
        soft.assertAll();
    }

    @Test
    void summariesMatchPython() {
        SoftAssertions soft = new SoftAssertions();
        assertThat(python.get("summaries")).hasSize(FOOD_CASES.size());
        for (int i = 0; i < FOOD_CASES.size(); i++) {
            List<SelectedFood> foods = FOOD_CASES.get(i).stream()
                    .map(f -> new SelectedFood("x", f.get("name"), new BigDecimal(f.get("amount")), f.get("unit")))
                    .toList();
            soft.assertThat(MealEditing.summarizeFoods(foods)).as("foods case " + i)
                    .isEqualTo(python.get("summaries").get(i).asString());
        }
        soft.assertAll();
    }

    private static String textOrNull(JsonNode n) { return n.isNull() ? null : n.asString(); }
}
