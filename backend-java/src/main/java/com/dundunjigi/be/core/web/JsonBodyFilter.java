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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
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

    /**
     * 미리 읽는 본문의 상한(1 MiB). M2a 의 JSON 본문은 수백 바이트이고 Caddy 는 12MB 에서 자르지만, 컨테이너 포트를 직접
     * 부르면 Caddy 를 거치지 않는다(mem_limit 512m). 상한을 넘으면 버퍼하지 않고 선검사를 건너뛴다 — 문법 오류는
     * 그래도 Spring 이 본문을 읽을 때 422 로 난다(헤더 검사보다 늦을 뿐).
     */
    static final int MAX_BUFFERED_BYTES = 1024 * 1024;

    /** API 밖(/health 등)은 본문을 볼 일이 없다. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + "/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isJsonLike(request.getContentType()) && request.getContentLengthLong() <= MAX_BUFFERED_BYTES) {
            // 길이를 모르면(chunked) 상한 + 1 까지만 읽어 본다
            byte[] head = request.getInputStream().readNBytes(MAX_BUFFERED_BYTES + 1);
            request = head.length <= MAX_BUFFERED_BYTES
                    ? new CachedBody(request, head)
                    : new ReplayedHead(request, head); // 넘었다 — 선검사 없이 읽은 만큼 되돌려 이어 붙인다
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
    public static boolean isJsonLike(String contentType) {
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
            return blocking(new ByteArrayInputStream(body));
        }

        @Override
        public BufferedReader getReader() {
            return reader(this, getInputStream());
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

    /** 상한을 넘은 chunked 본문. 이미 읽은 앞부분 뒤에 원래 스트림의 나머지를 이어 한 번만 내준다. */
    static final class ReplayedHead extends HttpServletRequestWrapper {
        private final ServletInputStream stream;

        ReplayedHead(HttpServletRequest request, byte[] head) throws IOException {
            super(request);
            this.stream = blocking(new SequenceInputStream(new ByteArrayInputStream(head), request.getInputStream()));
        }

        @Override
        public ServletInputStream getInputStream() {
            return stream;
        }

        @Override
        public BufferedReader getReader() {
            return reader(this, stream);
        }
    }

    private static BufferedReader reader(HttpServletRequest request, InputStream in) {
        String enc = request.getCharacterEncoding();
        Charset cs = enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc);
        return new BufferedReader(new InputStreamReader(in, cs));
    }

    /** 블로킹 읽기 전용 ServletInputStream. 비동기 읽기(ReadListener)는 쓰지 않는다. */
    private static ServletInputStream blocking(InputStream in) {
        return new ServletInputStream() {
            private boolean finished;

            @Override
            public int read() throws IOException {
                int b = in.read();
                finished = b < 0;
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = in.read(b, off, len);
                finished = n < 0;
                return n;
            }

            @Override
            public boolean isFinished() {
                return finished;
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
}
