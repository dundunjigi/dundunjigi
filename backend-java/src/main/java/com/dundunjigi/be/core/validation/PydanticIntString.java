package com.dundunjigi.be.core.validation;

import java.math.BigInteger;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 쿼리 파라미터 같은 <b>문자열</b>을 pydantic v2 lax {@code int} 처럼 읽는다 (NutritionContractTest 로 Python 과 맞춘 규칙).
 *
 * <ul>
 *   <li>앞뒤 유니코드 공백을 뗀다 (" 5" · "\t5\n" 받음)
 *   <li>부호 + ASCII 숫자 ("+5" · "05" 받음, "٥" · "５" · "0x5" · "1e1" 거부)
 *   <li>밑줄은 숫자 사이에 하나씩만 ("1_0" 받음, "1__0" · "+_5" · "_5" · "5_" 거부). 단 앞자리 0 구간은 밑줄을 몇 개든 받는다
 *       ("0__3" · "0_0_3" 받음, "0_" · "0__3_" 거부) — pydantic-core 가 앞 0 을 따로 떼어 읽는다 (UserStatesContractTest)
 *   <li>소수부가 0 뿐이면 정수 ("5.0" 받음, "5." · "5.5" 거부)
 * </ul>
 */
public final class PydanticIntString {

    /** 앞 0 구간(0 으로 시작해 0 · 밑줄이 이어지는 부분)은 밑줄이 자유롭고, 그 뒤는 숫자 사이 밑줄 하나씩. */
    private static final Pattern DIGITS = Pattern.compile(
            "[+-]?(0[0_]*0|0|0[0_]*[1-9][0-9]*(_[0-9]+)*|[1-9][0-9]*(_[0-9]+)*)");

    private PydanticIntString() {}

    /** 정수로 읽히면 값, 아니면 빈 값. 범위 검사는 부르는 쪽이 한다. */
    public static Optional<BigInteger> parse(String raw) {
        String s = strip(raw);
        Optional<BigInteger> whole = integer(s);
        if (whole.isPresent()) {
            return whole;
        }
        int dot = s.indexOf('.');
        if (dot >= 0 && dot < s.length() - 1 && s.substring(dot + 1).chars().allMatch(c -> c == '0')) {
            return integer(s.substring(0, dot));
        }
        return Optional.empty();
    }

    private static Optional<BigInteger> integer(String s) {
        if (DIGITS.matcher(s).matches()) {
            return Optional.of(new BigInteger(s.replace("_", "")));
        }
        return Optional.empty();
    }

    /** Rust {@code str::trim} — 유니코드 White_Space. */
    private static String strip(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isWhiteSpace(s.charAt(start))) {
            start++;
        }
        while (end > start && isWhiteSpace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    static boolean isWhiteSpace(char c) {
        return (c >= 0x09 && c <= 0x0D) || c == ' ' || c == 0x85 || c == 0xA0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000;
    }
}
