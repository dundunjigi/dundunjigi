package com.dundunjigi.be.core.auth;

import java.math.BigInteger;
import java.util.UUID;

/**
 * Python 3.12 {@code uuid.UUID(str)} 와 같은 규칙으로 UUID 문자열을 읽는다.
 *
 * <pre>
 * hex = hex.replace('urn:', '').replace('uuid:', '')
 * hex = hex.strip('{}').replace('-', '')
 * if len(hex) != 32: raise ValueError('badly formed hexadecimal UUID string')
 * int = int_(hex, 16)
 * </pre>
 *
 * <p>마지막 {@code int(hex, 16)} 은 16진 숫자만 받는 게 아니다 — 앞뒤 공백, {@code +} 부호, {@code 0x} 접두사, 숫자 사이 밑줄
 * 하나, 유니코드 십진 숫자(예: 전각 {@code ０})를 받는다. 길이 32 는 그것들까지 센 글자 수다. CPython
 * {@code PyLong_FromUnicodeObject} ({@code _PyUnicode_TransformDecimalAndSpaceToASCII} + {@code PyLong_FromString})를
 * 옮겼다 ({@code MealCursorParityTest} 가 실제 Python 과 대조한다).
 */
public final class PythonUuid {

    private static final String BAD = "badly formed hexadecimal UUID string";

    private PythonUuid() {}

    public static UUID parse(String raw) {
        String hex = raw.replace("urn:", "").replace("uuid:", "");
        hex = stripBraces(hex).replace("-", "");
        if (hex.codePointCount(0, hex.length()) != 32) {
            throw new IllegalArgumentException(BAD);
        }
        BigInteger value = pythonIntBase16(hex);
        // 32 글자로는 2^128 이상이 될 수 없고 '-' 는 이미 지워져 음수도 없다
        return new UUID(value.shiftRight(64).longValue(), value.longValue());
    }

    /** {@code int(s, 16)} — 못 읽으면 {@link IllegalArgumentException}. */
    private static BigInteger pythonIntBase16(String s) {
        // _PyUnicode_TransformDecimalAndSpaceToASCII: ASCII 는 그대로, 유니코드 공백은 ' ', 유니코드 십진 숫자는 '0'~'9'
        StringBuilder ascii = new StringBuilder(s.length());
        for (int cp : s.codePoints().toArray()) {
            if (cp < 128) {
                ascii.append((char) cp);
            } else if (isUnicodeSpace(cp)) {
                ascii.append(' ');
            } else if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                ascii.append((char) ('0' + Character.digit(cp, 10)));
            } else {
                throw new IllegalArgumentException(BAD);
            }
        }
        // PyLong_FromString(base=16) — 끝까지 다 읽어야 한다 (NUL 은 거기서 멈추므로 실패)
        String t = ascii.toString();
        int i = 0;
        int n = t.length();
        while (i < n && isAsciiSpace(t.charAt(i))) i++;
        if (i < n && (t.charAt(i) == '+' || t.charAt(i) == '-')) i++;
        if (i + 1 < n && t.charAt(i) == '0' && (t.charAt(i + 1) == 'x' || t.charAt(i + 1) == 'X')) {
            i += 2;
            if (i < n && t.charAt(i) == '_') i++; // 접두사 뒤 밑줄 하나는 된다
        }
        StringBuilder digits = new StringBuilder(32);
        boolean prevUnderscore = false;
        while (i < n) {
            char c = t.charAt(i);
            if (c == '_') {
                if (digits.isEmpty() || prevUnderscore) {
                    throw new IllegalArgumentException(BAD);
                }
                prevUnderscore = true;
            } else if (Character.digit(c, 16) >= 0 && c < 128) {
                digits.append(c);
                prevUnderscore = false;
            } else {
                break;
            }
            i++;
        }
        if (digits.isEmpty() || prevUnderscore) {
            throw new IllegalArgumentException(BAD);
        }
        while (i < n && isAsciiSpace(t.charAt(i))) i++;
        if (i != n) {
            throw new IllegalArgumentException(BAD);
        }
        return new BigInteger(digits.toString(), 16);
    }

    /** Py_ISSPACE — ASCII 공백 여섯 글자. */
    private static boolean isAsciiSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0x0b || c == 0x0c;
    }

    /** Py_UNICODE_ISSPACE 중 128 이상 (ASCII 는 그대로 남아 Py_ISSPACE 가 본다). */
    private static boolean isUnicodeSpace(int cp) {
        return cp == 0x85 || cp == 0xa0 || cp == 0x1680 || (cp >= 0x2000 && cp <= 0x200a) || cp == 0x2028
                || cp == 0x2029 || cp == 0x202f || cp == 0x205f || cp == 0x3000;
    }

    /** Python str.strip('{}') — 앞뒤의 { } 를 몇 개든 지운다. */
    private static String stripBraces(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == '{' || s.charAt(start) == '}')) start++;
        while (end > start && (s.charAt(end - 1) == '{' || s.charAt(end - 1) == '}')) end--;
        return s.substring(start, end);
    }
}
