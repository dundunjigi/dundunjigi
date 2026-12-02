package com.dundunjigi.be.core.web;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 쿼리 문자열을 Starlette({@code parse_qsl(keep_blank_values=True)} + 마지막 값 우선)처럼 읽는다.
 *
 * <p>서블릿 파라미터를 쓰지 않는 이유: 같은 키가 두 번 오면 Spring 은 쉼표로 이어 붙이지만 Python 은 마지막 값을 쓰고,
 * 깨진 UTF-8 퍼센트 인코딩을 Python 은 U+FFFD 로 바꿔 받는다. 이런 요청도 같은 답이 나가야 한다.
 */
public final class PythonQuery {

    private final Map<String, String> last;

    private PythonQuery(Map<String, String> last) {
        this.last = last;
    }

    /** {@code rawQuery} 는 디코딩 전 원문({@code HttpServletRequest#getQueryString}). null 이면 빈 쿼리. */
    public static PythonQuery parse(String rawQuery) {
        Map<String, String> values = new HashMap<>();
        if (rawQuery != null) {
            for (String pair : rawQuery.split("&", -1)) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String name = eq < 0 ? pair : pair.substring(0, eq);
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                values.put(unquote(name.replace('+', ' ')), unquote(value.replace('+', ' ')));
            }
        }
        return new PythonQuery(values);
    }

    /** 이름이 정확히 같은 키의 마지막 값. */
    public Optional<String> get(String name) {
        return Optional.ofNullable(last.get(name));
    }

    /**
     * Python {@code urllib.parse.unquote(s, 'utf-8', 'replace')}. 올바른 {@code %XX} 만 바이트로 풀고, 아닌 {@code %} 는
     * 글자 그대로 둔다. 연속한 바이트는 UTF-8 로 디코딩하고 깨진 부분은 U+FFFD 가 된다.
     */
    static String unquote(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length() && isHex(s.charAt(i + 1)) && isHex(s.charAt(i + 2))) {
                bytes.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                i += 3;
                continue;
            }
            flush(bytes, out);
            out.append(c);
            i++;
        }
        flush(bytes, out);
        return out.toString();
    }

    private static void flush(ByteArrayOutputStream bytes, StringBuilder out) {
        if (bytes.size() > 0) {
            out.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            bytes.reset();
        }
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
