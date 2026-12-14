package com.dundunjigi.be.core.text;

/** Python {@code str} 의 공백 규칙. Java 의 {@code String.strip} · {@link Character#isWhitespace} 와 다르다. */
public final class PythonStrings {

    private PythonStrings() {}

    /**
     * Python {@code str.isspace()}. Java {@link Character#isWhitespace} 와 다르다 — NBSP(U+00A0 · U+2007 · U+202F)와
     * U+0085 도 공백이다.
     */
    public static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || cp == 0x85 || cp == 0xA0 || cp == 0x2007 || cp == 0x202F;
    }

    /** Python {@code str.strip()} — {@link #isSpace} 인 글자를 앞뒤에서 뗀다. */
    public static String strip(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isSpace(s.codePointAt(start))) {
            start += Character.charCount(s.codePointAt(start));
        }
        while (end > start && isSpace(s.codePointBefore(end))) {
            end -= Character.charCount(s.codePointBefore(end));
        }
        return s.substring(start, end);
    }
}
