package com.dundunjigi.be.core.validation;

/**
 * pydantic {@code StringConstraints(strip_whitespace=True, min_length, max_length)}. 떼는 공백은 Rust {@code str::trim}
 * (유니코드 White_Space) 이다 — Python {@code str.strip()} 과 다르다: {@code \x1c}~{@code \x1f} 는 남기고
 * U+0085 · U+00A0 · U+3000 은 뗀다 (테스트 이미지 pydantic 2.14.4 에서 확인). 길이는 코드 포인트로 센다.
 */
public final class PydanticStrings {

    private PydanticStrings() {}

    public static String strip(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && PydanticIntString.isWhiteSpace(s.charAt(start))) {
            start++;
        }
        while (end > start && PydanticIntString.isWhiteSpace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    public static int length(String s) {
        return s.codePointCount(0, s.length());
    }
}
