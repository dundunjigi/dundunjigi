package com.dundunjigi.be.core.validation;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * JSON 노드를 pydantic v2 lax {@code Decimal} 처럼 읽는다 (MedicationsContractTest 로 Python 과 맞춘 규칙).
 *
 * <ul>
 *   <li>JSON 정수 → 그 값 그대로
 *   <li>JSON 실수 → <b>double 로 읽은 값</b> (pydantic 이 f64 로 받는다 — {@code 1.0000000000000000001} 은 1,
 *       {@code 0.30000000000000004} 는 소수 17자리). Infinity · NaN ({@code 1e400}) 은 거부
 *   <li>문자열 → Python {@code Decimal(str)}: 앞뒤 공백 · 부호 · {@code .5} · {@code 5.} · 지수 · 유니코드 숫자를 받고,
 *       밑줄은 어디 있든 지운다 ({@code "1__0"} · {@code "_1"}). {@code inf} · {@code nan} 은 읽히지만 유한하지 않아 거부, {@code 0x10} · 빈 문자열은 거부
 *   <li>불리언 · 배열 · 객체 → 거부. null 은 부르는 쪽이 먼저 본다
 * </ul>
 * 범위 · 자릿수 검사는 {@link #check} 로 따로 한다.
 */
public final class PydanticDecimal {

    /** 밑줄은 미리 다 지운 뒤라 숫자만 본다. 지수는 소수점 없이도 받는다 ({@code "1E1"}). */
    private static final Pattern NUMBER = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?");
    private static final Pattern NON_FINITE = Pattern.compile("[+-]?(inf|infinity|nan|snan[0-9]*)", Pattern.CASE_INSENSITIVE);

    private PydanticDecimal() {}

    /** 값을 읽는다. 읽을 수 없으면 422. */
    public static BigDecimal parse(JsonNode node, String field) {
        if (node.isIntegralNumber()) {
            return new BigDecimal(node.bigIntegerValue());
        }
        if (node.isNumber()) {
            double d = node.doubleValue();
            if (!Double.isFinite(d)) {
                throw new RequestValidationError(field, "finite");
            }
            return BigDecimal.valueOf(d);
        }
        if (node.isString()) {
            return fromString(node.asString(), field);
        }
        throw new RequestValidationError(field, "decimal_type");
    }

    /** pydantic {@code Field(gt=…, le=…, decimal_places=…)}. 자릿수는 끝의 0 을 빼고 센다 ({@code "1.2500"} 은 2자리). */
    public static BigDecimal check(BigDecimal v, String field, BigDecimal greaterThan, BigDecimal lessOrEqual,
                                   int decimalPlaces) {
        if (v.compareTo(greaterThan) <= 0 || v.compareTo(lessOrEqual) > 0) {
            throw new RequestValidationError(field, "range");
        }
        if (v.stripTrailingZeros().scale() > decimalPlaces) {
            throw new RequestValidationError(field, "decimal_places");
        }
        return v;
    }

    private static BigDecimal fromString(String raw, String field) {
        // pydantic 은 밑줄을 자리와 상관없이 지운다 ("1__0" · "_1" · "1e_1" 받음, "_" 는 빈 값이라 거부)
        String s = asciiDigits(stripPython(raw)).replace("_", "");
        if (NON_FINITE.matcher(s).matches()) {
            throw new RequestValidationError(field, "finite");
        }
        if (!NUMBER.matcher(s).matches()) {
            throw new RequestValidationError(field, "decimal_parsing");
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) { // 지수가 int 범위를 넘는다 — Python 은 받지만 범위 · 자릿수에서 422
            throw new RequestValidationError(field, "decimal_parsing");
        }
    }

    /** Python {@code Decimal} 은 유니코드 십진 숫자({@code "١"})도 읽는다. */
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

    /** Python {@code str.strip()} — {@code str.isspace()} 인 글자를 앞뒤에서 뗀다. */
    private static String stripPython(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isPythonSpace(s.charAt(start))) start++;
        while (end > start && isPythonSpace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static boolean isPythonSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85;
    }
}
