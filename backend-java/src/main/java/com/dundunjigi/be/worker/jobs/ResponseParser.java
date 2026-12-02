package com.dundunjigi.be.worker.jobs;

import com.dundunjigi.be.core.text.PythonStrings;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * {@code AnalyzeMealResponse} 검증 — Python {@code analyze_meal.call_ai} · {@code _parse_item} · {@code _text}.
 *
 * <p>계약과 다르면 던진다 — AI 실패로 다룬다. DB 가 거부할 값(길이 · NUL · 자릿수 · CHECK)을 여기서 미리 걸러야 쓰기에서
 * 트랜잭션이 깨지지 않는다. 숫자는 Python {@code Decimal(str(x))} 와 같은 값으로 읽는다.
 */
public final class ResponseParser {

    /** {@code meal_items.estimated_amount} 가 Numeric(8, 2) 다. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999.99");
    /** original_food_name · display_name 이 String(255), estimated_unit 이 String(32). */
    private static final int MAX_NAME_LEN = 255;
    private static final int MAX_UNIT_LEN = 32;

    /** 이 크기를 넘으면 어느 범위에도 들지 않는다 — 거대한 지수를 setScale 하지 않고 바로 거른다. */
    private static final BigDecimal TOO_LARGE = new BigDecimal("1E+7");

    /** 밑줄 · 공백은 미리 정리한 뒤라 숫자만 본다 (PydanticDecimal 과 같은 모양). */
    private static final Pattern NUMBER = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?");
    private static final Pattern NON_FINITE =
            Pattern.compile("[+-]?(inf|infinity|s?nan[0-9]*)", Pattern.CASE_INSENSITIVE);

    private ResponseParser() {}

    public static Analysis parse(Map<String, Object> response) {
        Object modelVersion = required(response, "modelVersion");
        Object safetyStatus = required(response, "safetyStatus");
        List<Recognized> items = new ArrayList<>();
        for (Object raw : iterate(required(response, "items"))) {
            items.add(parseItem(raw, modelVersion, safetyStatus));
        }
        return new Analysis(Objects.toString(safetyStatus, null), List.copyOf(items));
    }

    /** Python {@code response[key]} — 키가 없으면 KeyError. 값의 타입은 보지 않는다. */
    private static Object required(Map<String, Object> map, String key) {
        if (!map.containsKey(key)) {
            throw new IllegalArgumentException(key + " 가 없다");
        }
        return map.get(key);
    }

    /** Python {@code for raw in items} — 빈 dict · 빈 문자열은 0회 돈다. 그 밖의 비-리스트는 항목을 읽다가 TypeError 다. */
    private static List<?> iterate(Object items) {
        if (items instanceof List<?> list) {
            return list;
        }
        if ((items instanceof Map<?, ?> m && m.isEmpty()) || (items instanceof String s && s.isEmpty())) {
            return List.of();
        }
        throw new IllegalArgumentException("items 가 목록이 아니다");
    }

    private static Recognized parseItem(Object value, Object modelVersion, Object safetyStatus) {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("항목이 객체가 아니다");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> raw = (Map<String, Object>) value;
        String name = text(required(raw, "originalFoodName"), "originalFoodName", MAX_NAME_LEN);
        String unit = text(required(raw, "unit"), "unit", MAX_UNIT_LEN);

        Object foodRefId = raw.get("candidateFoodRefId");
        if (foodRefId != null && !(foodRefId instanceof String)) {
            // 숫자로 오면 varchar = integer 비교로 쿼리가 깨진다
            throw new IllegalArgumentException("candidateFoodRefId 가 문자열이 아니다");
        }

        BigDecimal amount = quantize(decimal(required(raw, "estimatedAmount")), 2);
        if (amount == null || amount.signum() < 0 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("estimatedAmount 가 범위를 벗어났다");
        }

        // meal_items.confidence 는 Numeric(4, 3) + CHECK 0~1 이다
        BigDecimal confidence = quantize(decimal(required(raw, "confidence")), 3);
        if (confidence == null || confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("confidence 가 0~1 을 벗어났다");
        }

        // AI 가 원래 뭐라고 했는지의 보관 자리다. 여기서 양을 다시 읽지 않는다.
        Map<String, Object> kept = new LinkedHashMap<>();
        kept.put("modelVersion", modelVersion);
        kept.put("safetyStatus", safetyStatus);
        kept.put("item", raw);
        return new Recognized(name, amount, unit, confidence, (String) foodRefId, Collections.unmodifiableMap(kept));
    }

    /** 앞뒤 공백(Python {@code str.strip})을 떼고 컬럼에 들어갈 수 있는지 본다. NUL 은 Postgres 가 거부한다. */
    private static String text(Object value, String field, int maxLen) {
        if (!(value instanceof String s) || PythonStrings.strip(s).isEmpty()) {
            throw new IllegalArgumentException(field + " 가 비었다");
        }
        String stripped = PythonStrings.strip(s);
        if (stripped.codePointCount(0, stripped.length()) > maxLen || stripped.indexOf('\u0000') >= 0) {
            throw new IllegalArgumentException(field + " 를 저장할 수 없다");
        }
        return stripped;
    }

    /**
     * Python {@code Decimal(str(x))}. JSON 실수는 Python 에서 float 라 {@code str} 이 최단 표기다 — BigDecimal 로 읽은
     * 실수도 double 을 거쳐 같은 값으로 만든다. 불리언({@code "True"}) · None · 목록은 읽을 수 없다. 유한하지 않으면 던진다
     * (Python 은 quantize 나 범위 비교에서 InvalidOperation).
     */
    private static BigDecimal decimal(Object value) {
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof BigInteger i) {
            return new BigDecimal(i);
        }
        if (value instanceof BigDecimal || value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException("유한한 수가 아니다");
            }
            return BigDecimal.valueOf(d);
        }
        if (value instanceof String s) {
            return fromString(s);
        }
        throw new IllegalArgumentException("수가 아니다");
    }

    /** Python {@code decimal.Decimal(str)}: 앞뒤 공백 · 밑줄(자리 무관) · 유니코드 숫자를 받는다. NaN · Infinity 는 던진다. */
    private static BigDecimal fromString(String raw) {
        String s = asciiDigits(PythonStrings.strip(raw)).replace("_", "");
        if (NON_FINITE.matcher(s).matches()) {
            throw new IllegalArgumentException("유한한 수가 아니다");
        }
        if (!NUMBER.matcher(s).matches()) {
            throw new IllegalArgumentException("수로 읽을 수 없다");
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) { // 지수가 int 를 넘는다 — Python 은 읽지만 quantize 에서 InvalidOperation
            throw new IllegalArgumentException("수로 읽을 수 없다");
        }
    }

    private static String asciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        s.codePoints().forEach(c -> {
            if (c > 0x7F && Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER) {
                b.append((char) ('0' + Character.digit(c, 10)));
            } else {
                b.appendCodePoint(c);
            }
        });
        return b.toString();
    }

    /**
     * Python {@code quantize(Decimal("0.01"))} — 기본 반올림 HALF_EVEN. 범위 밖이 확실한 큰 수는 null(호출부가 범위 오류로
     * 던진다). 아주 작은 수는 0 이다 — 거대한 지수를 setScale 하면 10^n 을 실제로 만들어 멈춘다.
     */
    private static BigDecimal quantize(BigDecimal v, int scale) {
        if (v.abs().compareTo(TOO_LARGE) >= 0) {
            return null;
        }
        if (v.abs().compareTo(BigDecimal.ONE.movePointLeft(scale + 1)) < 0) {
            return BigDecimal.ZERO.setScale(scale);
        }
        return v.setScale(scale, RoundingMode.HALF_EVEN);
    }
}
