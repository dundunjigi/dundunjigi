package com.dundunjigi.be.core.text;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * {@code json.loads} 가 만든 값의 Python {@code repr} · {@code str}. 422 메시지({@code f"...: {value!r}"})를 글자까지 맞춘다
 * ({@code PythonReprParityTest} 가 테스트 이미지의 Python 3.12 와 대조한다).
 *
 * <p>옮긴 CPython 3.12 함수:
 * <ul>
 *   <li>str — {@code Objects/unicodeobject.c::unicode_repr}: 따옴표 고르기(작은따옴표 기본, {@code '} 만 있고 {@code "} 가
 *       없으면 큰따옴표), {@code \\} · 고른 따옴표 · {@code \t \n \r} 이스케이프, 0x20 미만 · 0x7f 는 {@code \xNN},
 *       그 밖은 {@code Py_UNICODE_ISPRINTABLE} 이면 그대로 아니면 {@code \xNN} / {@code \\uNNNN} / {@code \UNNNNNNNN}.
 *   <li>isprintable — {@code Tools/unicode/makeunicodedata.py}: 범주 Cc · Cf · Cs · Co · Cn · Zl · Zp · Zs 는 인쇄 불가,
 *       단 ASCII 공백은 인쇄 가능. 범주는 Java {@link Character#getType} 로 본다 — Java 21 과 Python 3.12 는 둘 다
 *       Unicode 15.0 이다 (툴체인을 올리면 다시 대조할 것).
 *   <li>float — {@code Python/pystrtod.c::PyOS_double_to_string(x, 'r', 0, Py_DTSF_ADD_DOT_0)}: 최단 왕복 자릿수,
 *       10진 지수 e 가 {@code -4 <= e < 16} 이면 고정소수점(.0 보장), 아니면 {@code d.ddde+XX}(지수 최소 2자리).
 *   <li>int · bool · None · list · dict — {@code long_to_decimal_string} · {@code True}/{@code False} · {@code None} ·
 *       {@code [a, b]} · {@code {'k': v}}.
 * </ul>
 */
public final class PythonRepr {

    private PythonRepr() {}

    /** Python {@code repr(value)}. */
    public static String repr(JsonNode v) {
        StringBuilder b = new StringBuilder();
        append(b, v);
        return b.toString();
    }

    /** Python {@code str(value)} — 문자열은 그대로, 나머지는 {@link #repr} 와 같다. */
    public static String str(JsonNode v) {
        return v.isString() ? v.asString() : repr(v);
    }

    private static void append(StringBuilder b, JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            b.append("None");
        } else if (v.isBoolean()) {
            b.append(v.booleanValue() ? "True" : "False");
        } else if (v.isString()) {
            b.append(reprString(v.asString()));
        } else if (v.isIntegralNumber()) {
            b.append(v.bigIntegerValue());
        } else if (v.isNumber()) {
            b.append(reprFloat(toDouble(v)));
        } else if (v.isArray()) {
            b.append('[');
            boolean first = true;
            for (JsonNode e : v) {
                if (!first) {
                    b.append(", ");
                }
                first = false;
                append(b, e);
            }
            b.append(']');
        } else if (v.isObject()) {
            b.append('{');
            boolean first = true;
            for (Iterator<Map.Entry<String, JsonNode>> it = v.properties().iterator(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                if (!first) {
                    b.append(", ");
                }
                first = false;
                b.append(reprString(e.getKey())).append(": ");
                append(b, e.getValue());
            }
            b.append('}');
        } else {
            throw new IllegalArgumentException("json.loads 가 만들지 않는 노드: " + v.getNodeType());
        }
    }

    /** json.loads 는 소수점 · 지수가 있는 숫자를 float 로 읽는다. BigDecimal 로 읽혔어도 float 로 맞춘다. */
    private static double toDouble(JsonNode v) {
        if (v.isDouble() || v.isFloat()) {
            return v.doubleValue();
        }
        return Double.parseDouble(v.decimalValue().toString());
    }

    /** {@code unicode_repr}. */
    public static String reprString(String s) {
        boolean hasSingle = s.indexOf('\'') >= 0;
        boolean hasDouble = s.indexOf('"') >= 0;
        char quote = hasSingle && !hasDouble ? '"' : '\'';
        StringBuilder b = new StringBuilder(s.length() + 2).append(quote);
        s.codePoints().forEach(ch -> {
            if (ch == quote || ch == '\\') {
                b.append('\\').appendCodePoint(ch);
            } else if (ch == '\t') {
                b.append("\\t");
            } else if (ch == '\n') {
                b.append("\\n");
            } else if (ch == '\r') {
                b.append("\\r");
            } else if (ch < ' ' || ch == 0x7f) {
                hex(b, "\\x", ch, 2);
            } else if (ch < 0x7f) {
                b.appendCodePoint(ch);
            } else if (isPrintable(ch)) {
                b.appendCodePoint(ch);
            } else if (ch <= 0xff) {
                hex(b, "\\x", ch, 2);
            } else if (ch <= 0xffff) {
                hex(b, "\\u", ch, 4);
            } else {
                hex(b, "\\U", ch, 8);
            }
        });
        return b.append(quote).toString();
    }

    private static void hex(StringBuilder b, String prefix, int ch, int width) {
        String h = Integer.toHexString(ch);
        b.append(prefix).append("0".repeat(width - h.length())).append(h);
    }

    /** Python {@code str.isprintable()} 의 글자 단위 판정. */
    static boolean isPrintable(int cp) {
        if (cp == ' ') {
            return true;
        }
        return switch (Character.getType(cp)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                    Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SPACE_SEPARATOR -> false;
            default -> true;
        };
    }

    /** {@code float_repr} — Python {@code repr(float)}. */
    public static String reprFloat(double d) {
        if (Double.isNaN(d)) {
            return "nan";
        }
        if (Double.isInfinite(d)) {
            return d > 0 ? "inf" : "-inf";
        }
        if (d == 0) {
            return 1 / d < 0 ? "-0.0" : "0.0";
        }
        BigDecimal shortest = shortest(Math.abs(d));
        String digits = shortest.unscaledValue().toString();
        int exp = digits.length() - 1 - shortest.scale(); // d.ddd × 10^exp
        String sign = d < 0 ? "-" : "";
        if (-4 <= exp && exp < 16) {
            String plain = shortest.toPlainString();
            return sign + (plain.indexOf('.') >= 0 ? plain : plain + ".0");
        }
        String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
        int absExp = Math.abs(exp);
        return sign + mantissa + "e" + (exp < 0 ? "-" : "+") + (absExp < 10 ? "0" : "") + absExp;
    }

    /**
     * 양수 유한 double 을 왕복하는 최단 10진수 (dtoa mode 0). JDK 19+ {@link Double#toString} 도 최단이지만 최단이 1자리일
     * 때는 1~2자리 중 가장 가까운 것을 고른다(예: 5e-324 → 4.9E-324). 그때 1자리로 왕복되는 값이 있으면 그것을 쓴다.
     */
    private static BigDecimal shortest(double x) {
        BigDecimal jdk = new BigDecimal(Double.toString(x)).stripTrailingZeros();
        if (jdk.precision() != 2) {
            return jdk;
        }
        BigDecimal exact = new BigDecimal(x);
        BigDecimal best = null;
        int scale = jdk.scale() - 1; // 1자리 후보의 자리
        BigInteger lead = jdk.unscaledValue().divide(BigInteger.TEN);
        for (BigInteger c : new BigInteger[] {lead, lead.add(BigInteger.ONE)}) {
            if (c.signum() == 0) {
                continue;
            }
            BigDecimal cand = new BigDecimal(c, scale).stripTrailingZeros();
            if (Double.parseDouble(cand.toString()) != x) {
                continue;
            }
            if (best == null || cand.subtract(exact).abs().compareTo(best.subtract(exact).abs()) < 0) {
                best = cand;
            }
        }
        return best == null ? jdk : best;
    }
}
