package com.dundunjigi.be.core.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonReadFeature;

/**
 * JSON 본문을 미리 읽어 두어 핸들러 인자를 풀기 전에 문법을 볼 수 있게 한다.
 *
 * <p>FastAPI 는 ① JSON 문법 → ② 의존성(X-User-Id) → ③ 본문 검증 순으로 본다. Spring 은 인자 순서대로 풀어서
 * 헤더를 먼저 두면 ①이 ②보다 늦고, 본문을 먼저 두면 ③이 ②보다 빠르다. 그래서 ①만 따로 떼어
 * {@code CurrentUserIdResolver} 가 헤더보다 먼저 부른다 (UsersContractTest.patch_broken_json_without_header).
 */
@Component
public class JsonBodyFilter extends OncePerRequestFilter {

    /** Python json.loads 처럼 NaN · Infinity 를 문법으로는 받는다 — 거부는 ③(값 검증)의 몫이다. */
    private static final JsonFactory LENIENT = JsonFactory.builder()
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isJsonLike(request.getContentType())) {
            request = new CachedBody(request, request.getInputStream().readAllBytes());
        }
        chain.doFilter(request, response);
    }

    /**
     * 본문이 JSON 문법에 어긋나면 true. FastAPI 와 같이 Content-Type 이 JSON 계열이고 본문이 비어 있지 않을 때만 본다 —
     * 그 밖(빈 본문 · text/plain · Content-Type 없음)은 ③에서 422 가 난다.
     */
    public static boolean hasSyntaxError(HttpServletRequest request) {
        CachedBody cached = WebUtils.getNativeRequest(request, CachedBody.class);
        if (cached == null || cached.body.length == 0) {
            return false;
        }
        // 값 하나만 있어야 한다 — json.loads 는 뒤에 남은 글자를 "Extra data" 로 거부한다
        try (JsonParser p = LENIENT.createParser(ObjectReadContext.empty(), cached.body)) {
            if (p.nextToken() == null) {
                return true; // 공백뿐
            }
            p.skipChildren();
            return p.nextToken() != null;
        } catch (JacksonException e) {
            return true;
        }
    }

    /** FastAPI 의 판정과 같다: application/json 또는 application/*+json (대소문자 무시). */
    static boolean isJsonLike(String contentType) {
        if (contentType == null) {
            return false;
        }
        MediaType type;
        try {
            type = MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException e) {
            return false;
        }
        String subtype = type.getSubtype().toLowerCase(Locale.ROOT);
        return type.getType().equalsIgnoreCase("application") && (subtype.equals("json") || subtype.endsWith("+json"));
    }

    /** 미리 읽은 본문을 다시 내준다. */
    static final class CachedBody extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String enc = getCharacterEncoding();
            Charset cs = enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc);
            return new BufferedReader(new InputStreamReader(getInputStream(), cs));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
