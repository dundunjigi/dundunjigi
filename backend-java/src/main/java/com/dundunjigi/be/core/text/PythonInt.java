package com.dundunjigi.be.core.text;

import java.math.BigInteger;
import java.util.Optional;

/**
 * CPython 3.12 {@code int(str)} ({@code PythonIntParityTest} 가 테스트 이미지와 대조한다). pydantic 의 int 규칙
 * ({@code core.validation.PydanticIntString}) 과 다르다 — 유니코드 십진 숫자를 받고 {@code "5.0"} 은 거부한다.
 *
 * <p>옮긴 함수: {@code _PyUnicode_TransformDecimalAndSpaceToASCII} (0x7F 이상의 공백 → {@code ' '}, 십진 숫자 → ASCII,
 * 그 밖이면 실패) → {@code PyLong_FromString(base=10)} (앞뒤 ASCII 공백, 부호 하나, 숫자 사이 밑줄 하나씩) → 자릿수
 * 상한 4300 ({@code sys.get_int_max_str_digits()} 기본값, 넘으면 ValueError).
 */
public final class PythonInt {

    static final int MAX_STR_DIGITS = 4300;

    private PythonInt() {}

    /** 정수로 읽히면 값, {@code ValueError} 면 empty. */
    public static Optional<BigInteger> parse(String s) {
        StringBuilder ascii = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp < 127) {
                ascii.append((char) cp);
            } else if (PythonStrings.isSpace(cp)) {
                ascii.append(' ');
            } else if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) {
                ascii.append((char) ('0' + Character.digit(cp, 10)));
            } else {
                return Optional.empty();
            }
        }

        String t = ascii.toString();
        int n = t.length();
        int i = 0;
        while (i < n && isAsciiSpace(t.charAt(i))) {
            i++;
        }
        boolean negative = false;
        if (i < n && (t.charAt(i) == '+' || t.charAt(i) == '-')) {
            negative = t.charAt(i) == '-';
            i++;
        }
        StringBuilder digits = new StringBuilder();
        while (i < n) {
            char c = t.charAt(i);
            if (isDigit(c)) {
                digits.append(c);
            } else if (c == '_' && digits.length() > 0 && isDigit(t.charAt(i - 1)) && i + 1 < n
                    && isDigit(t.charAt(i + 1))) {
                // 숫자 사이의 밑줄 하나만
            } else {
                break;
            }
            i++;
        }
        while (i < n && isAsciiSpace(t.charAt(i))) {
            i++;
        }
        if (digits.length() == 0 || i != n || digits.length() > MAX_STR_DIGITS) {
            return Optional.empty();
        }
        BigInteger v = new BigInteger(digits.toString());
        return Optional.of(negative ? v.negate() : v);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** {@code Py_ISSPACE} — ASCII 공백만 ({@code \x1c}~{@code \x1f} 는 아니다). */
    private static boolean isAsciiSpace(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }
}
