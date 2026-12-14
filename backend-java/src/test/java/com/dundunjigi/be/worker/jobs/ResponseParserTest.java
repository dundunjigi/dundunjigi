package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Python {@code analyze_meal.call_ai} · {@code _parse_item} · {@code _text}. 기대값은 전부 Python 으로 확인했다
 * ({@code _parse_item({...}, model_version='v', safety_status='SAFE')}).
 */
class ResponseParserTest {

    private static Map<String, Object> item() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("originalFoodName", "참치김밥");
        m.put("estimatedAmount", 250);
        m.put("unit", "g");
        m.put("confidence", new BigDecimal("0.62"));
        m.put("candidateFoodRefId", null);
        m.put("clarifyQuestion", null);
        return m;
    }

    private static Map<String, Object> item(String key, Object value) {
        Map<String, Object> m = item();
        m.put(key, value);
        return m;
    }

    private static Map<String, Object> response(Object items) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("mealId", "m");
        r.put("modelVersion", "v");
        r.put("safetyStatus", "SAFE");
        r.put("items", items);
        return r;
    }

    private static Recognized parseOne(Map<String, Object> item) {
        List<Recognized> items = ResponseParser.parse(response(List.of(item))).items();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private static void rejects(Map<String, Object> item, String message) {
        assertThatThrownBy(() -> parseOne(item)).isInstanceOf(IllegalArgumentException.class).hasMessage(message);
    }

    private static void rejects(Map<String, Object> item) {
        assertThatThrownBy(() -> parseOne(item)).isInstanceOf(RuntimeException.class);
    }

    // ── 정상 ─────────────────────────────────────────────────

    @Test
    void parsesAWellFormedItem() {
        Map<String, Object> original = item("candidateFoodRefId", "D000123");
        Analysis analysis = ResponseParser.parse(response(List.of(original)));

        assertThat(analysis.safetyStatus()).isEqualTo("SAFE");
        Recognized r = analysis.items().get(0);
        assertThat(r.name()).isEqualTo("참치김밥");
        assertThat(r.amount()).isEqualTo(new BigDecimal("250.00"));
        assertThat(r.unit()).isEqualTo("g");
        assertThat(r.confidence()).isEqualTo(new BigDecimal("0.620"));
        assertThat(r.foodRefId()).isEqualTo("D000123");
        assertThat(r.raw()).containsExactly(Map.entry("modelVersion", "v"), Map.entry("safetyStatus", "SAFE"),
                Map.entry("item", original));
    }

    @Test
    void itemsMayBeEmpty() {
        assertThat(ResponseParser.parse(response(List.of())).items()).isEmpty();
    }

    // ── 이름 · 단위 ──────────────────────────────────────────

    @Test
    void nameAndUnitAreStrippedLikePython() {
        Map<String, Object> m = item("originalFoodName", " \t참치김밥　");
        m.put("unit", " g ");
        Recognized r = parseOne(m);
        assertThat(r.name()).isEqualTo("참치김밥");
        assertThat(r.unit()).isEqualTo("g");
    }

    @Test
    void blankOrNonStringNameIsEmpty() {
        rejects(item("originalFoodName", " "), "originalFoodName 가 비었다");
        rejects(item("originalFoodName", ""), "originalFoodName 가 비었다");
        rejects(item("originalFoodName", 5), "originalFoodName 가 비었다");
        rejects(item("originalFoodName", null), "originalFoodName 가 비었다");
        rejects(item("unit", " "), "unit 가 비었다");
    }

    @Test
    void nameLengthIsCountedInCodePoints() {
        assertThat(parseOne(item("originalFoodName", "가".repeat(255))).name()).hasSize(255);
        rejects(item("originalFoodName", "가".repeat(256)), "originalFoodName 를 저장할 수 없다");
        assertThat(parseOne(item("originalFoodName", "😀".repeat(255))).name()).isEqualTo("😀".repeat(255));
        rejects(item("originalFoodName", "😀".repeat(256)), "originalFoodName 를 저장할 수 없다");
    }

    @Test
    void nulCannotBeStored() {
        rejects(item("originalFoodName", "김\u0000밥"), "originalFoodName 를 저장할 수 없다");
    }

    @Test
    void unitIsAtMost32() {
        assertThat(parseOne(item("unit", "a".repeat(32))).unit()).hasSize(32);
        rejects(item("unit", "a".repeat(33)), "unit 를 저장할 수 없다");
    }

    @Test
    void missingRequiredKeysFail() {
        for (String key : List.of("originalFoodName", "unit", "estimatedAmount", "confidence")) {
            Map<String, Object> m = item();
            m.remove(key);
            rejects(m);
        }
    }

    // ── candidateFoodRefId ───────────────────────────────────

    @Test
    void candidateMustBeAStringOrAbsent() {
        rejects(item("candidateFoodRefId", 123), "candidateFoodRefId 가 문자열이 아니다");
        Map<String, Object> absent = item();
        absent.remove("candidateFoodRefId");
        assertThat(parseOne(absent).foodRefId()).isNull();
        assertThat(parseOne(item("candidateFoodRefId", null)).foodRefId()).isNull();
    }

    // ── estimatedAmount ──────────────────────────────────────

    @Test
    void amountIsQuantizedHalfEvenLikePython() {
        assertThat(parseOne(item("estimatedAmount", 250)).amount()).isEqualTo(new BigDecimal("250.00"));
        assertThat(parseOne(item("estimatedAmount", new BigDecimal("0.005"))).amount()).isEqualTo("0.00");
        assertThat(parseOne(item("estimatedAmount", new BigDecimal("0.015"))).amount()).isEqualTo("0.02");
        assertThat(parseOne(item("estimatedAmount", 0.015)).amount()).isEqualTo("0.02");
        assertThat(parseOne(item("estimatedAmount", new BigDecimal("999999.994"))).amount()).isEqualTo("999999.99");
        // Python: Decimal('-0.001').quantize → Decimal('-0.00'), 0 <= -0.00 는 참
        assertThat(parseOne(item("estimatedAmount", new BigDecimal("-0.001"))).amount()).isEqualByComparingTo("0");
        assertThat(parseOne(item("estimatedAmount", 3L)).amount()).isEqualTo("3.00");
    }

    @Test
    void jsonFloatsAreReadAsPythonFloats() {
        // Python json.loads 는 실수를 float 로 읽는다 — 17자리를 넘는 꼬리는 사라진다
        assertThat(parseOne(item("estimatedAmount", new BigDecimal("0.0050000000000000001"))).amount())
                .isEqualTo("0.00");
        // 1e400 은 float inf → quantize 가 InvalidOperation
        rejects(item("estimatedAmount", new BigDecimal("1E+400")));
    }

    @Test
    void amountOutOfRangeFails() {
        rejects(item("estimatedAmount", new BigDecimal("999999.995")), "estimatedAmount 가 범위를 벗어났다");
        rejects(item("estimatedAmount", -1), "estimatedAmount 가 범위를 벗어났다");
        rejects(item("estimatedAmount", new BigInteger("12345678901234567890")), "estimatedAmount 가 범위를 벗어났다");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"12|12.00", "1_0|10.00", "' 3 '|3.00", "' 3 '|3.00", "1__0|10.00",
            "_1|1.00", "1e_1|10.00", "1_.5|1.50", ".5|0.50", "5.|5.00", "+1|1.00", "1E+2|100.00", "١٢|12.00",
            "-0|0.00", "1e-999999999|0.00", "'\u001c3'|3.00",
            // 지수가 int 를 넘어도 Python decimal maxcontext 안이면 읽는다 (AnalyzeMealParityTest 로 확인)
            "1E-2147483649|0.00", "-1E-2147483649|0.00", "0E+2147483648|0.00", "0E+999999999999999999|0.00",
            "1E-1999999999999999997|0.00", "0.1E-1999999999999999996|0.00"})
    void amountStringsFollowPythonDecimal(String text, String expected) {
        assertThat(parseOne(item("estimatedAmount", text)).amount()).isEqualByComparingTo(expected).hasScaleOf(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "", "_", "0x10", "1 0", "​3", "NaN", "Infinity", "-inf", "sNaN", "1e999999",
            "1e999999999", "1E+2147483648", "0E+1000000000000000000", "1E-1999999999999999998",
            "10E-1999999999999999998"})
    void unreadableAmountStringsFail(String text) {
        rejects(item("estimatedAmount", text));
    }

    @Test
    void nonNumericAmountsFail() {
        rejects(item("estimatedAmount", true));
        rejects(item("estimatedAmount", null));
        rejects(item("estimatedAmount", List.of(1)));
        rejects(item("estimatedAmount", Double.NaN));
        rejects(item("estimatedAmount", Double.POSITIVE_INFINITY));
    }

    @Test
    void rawKeepsJsonFloatsAsPythonFloats() {
        Map<String, Object> m = item("clarifyQuestion", new BigDecimal("0.1000000000000000000001"));
        m.put("estimatedAmount", new BigDecimal("1E-400"));
        @SuppressWarnings("unchecked")
        Map<String, Object> kept = (Map<String, Object>) parseOne(m).raw().get("item");
        assertThat(kept.get("clarifyQuestion")).isEqualTo(new BigDecimal("0.1"));
        assertThat((BigDecimal) kept.get("estimatedAmount")).isEqualByComparingTo("0");
        assertThat(kept.get("unit")).isEqualTo("g");
    }

    /** Python 은 float inf 를 {@code Infinity} 로 써 jsonb 가 거부한다 — 쓰기 실패와 같은 AI 실패로 미리 던진다. */
    @Test
    void infiniteFloatAnywhereInRawFails() {
        rejects(item("clarifyQuestion", new BigDecimal("1E+999")));
        rejects(item("clarifyQuestion", List.of(Map.of("x", new BigDecimal("-1E+999")))));
    }

    // ── confidence ───────────────────────────────────────────

    @Test
    void confidenceIsQuantizedToThreePlacesHalfEven() {
        assertThat(parseOne(item("confidence", new BigDecimal("0.9995"))).confidence()).isEqualTo("1.000");
        assertThat(parseOne(item("confidence", new BigDecimal("1.0005"))).confidence()).isEqualTo("1.000");
        assertThat(parseOne(item("confidence", "0.5")).confidence()).isEqualTo("0.500");
        rejects(item("confidence", new BigDecimal("1.0015")), "confidence 가 0~1 을 벗어났다");
        rejects(item("confidence", new BigDecimal("1.5")), "confidence 가 0~1 을 벗어났다");
    }

    // ── 응답 모양 ────────────────────────────────────────────

    @Test
    void missingTopLevelKeysFail() {
        for (String key : List.of("modelVersion", "safetyStatus", "items")) {
            Map<String, Object> r = response(List.of(item()));
            r.remove(key);
            assertThatThrownBy(() -> ResponseParser.parse(r)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void topLevelValuesAreNotTypeChecked() {
        Map<String, Object> r = response(List.of(item()));
        r.put("modelVersion", null);
        r.put("safetyStatus", 7);
        Recognized parsed = ResponseParser.parse(r).items().get(0);
        assertThat(parsed.raw()).containsEntry("modelVersion", null).containsEntry("safetyStatus", 7);
    }

    /** Python {@code for raw in response["items"]} — 빈 dict · 빈 문자열은 항목 0개, 나머지 비-리스트는 예외. */
    @Test
    void itemsIterateLikePython() {
        assertThat(ResponseParser.parse(response(Map.of())).items()).isEmpty();
        assertThat(ResponseParser.parse(response("")).items()).isEmpty();
        for (Object bad : new Object[] {Map.of("a", 1), "x", 5, true}) {
            assertThatThrownBy(() -> ResponseParser.parse(response(bad))).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> ResponseParser.parse(response(null))).isInstanceOf(RuntimeException.class);
        List<Object> notMaps = new ArrayList<>();
        notMaps.add("x");
        assertThatThrownBy(() -> ResponseParser.parse(response(notMaps))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> ResponseParser.parse(response(List.of(List.of(1)))))
                .isInstanceOf(RuntimeException.class);
    }
}
