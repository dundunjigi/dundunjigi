package com.dundunjigi.be.core.web;

import java.io.ByteArrayOutputStream;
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
            decodeUtf8Replace(bytes.toByteArray(), out);
            bytes.reset();
        }
    }

    /**
     * CPython {@code bytes.decode('utf-8', 'replace')}. 깨진 곳마다 "최대 부분열" 하나를 U+FFFD 하나로 바꾸고, 어긋난
     * 바이트부터 다시 읽는다. JDK 디코더는 서로게이트 자리(ED A0..BF)를 한 덩어리로 바꿔 개수가 다르다
     * ({@code %ED%A0%80} — Python 3개, JDK 1개).
     */
    static void decodeUtf8Replace(byte[] b, StringBuilder out) {
        int i = 0;
        while (i < b.length) {
            int lead = b[i] & 0xFF;
            if (lead < 0x80) {
                out.append((char) lead);
                i++;
                continue;
            }
            int need;
            int lo = 0x80;
            int hi = 0xBF;
            if (lead >= 0xC2 && lead <= 0xDF) {
                need = 1;
            } else if (lead >= 0xE0 && lead <= 0xEF) {
                need = 2;
                if (lead == 0xE0) {
                    lo = 0xA0;
                } else if (lead == 0xED) {
                    hi = 0x9F;
                }
            } else if (lead >= 0xF0 && lead <= 0xF4) {
                need = 3;
                if (lead == 0xF0) {
                    lo = 0x90;
                } else if (lead == 0xF4) {
                    hi = 0x8F;
                }
            } else {
                out.append('�'); // 80..C1 · F5..FF 는 시작 바이트가 될 수 없다
                i++;
                continue;
            }
            int cp = lead & (0x3F >> need);
            int j = i + 1;
            boolean ok = true;
            for (int k = 0; k < need; k++, j++) {
                int c = j < b.length ? b[j] & 0xFF : -1;
                int min = k == 0 ? lo : 0x80;
                int max = k == 0 ? hi : 0xBF;
                if (c < min || c > max) {
                    ok = false;
                    break;
                }
                cp = (cp << 6) | (c & 0x3F);
            }
            if (ok) {
                out.appendCodePoint(cp);
            } else {
                out.append('�');
            }
            i = j;
        }
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
