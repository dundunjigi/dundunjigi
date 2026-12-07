package com.dundunjigi.be.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class JsonBodyFilterTest {

    /** 필터를 거친 요청(다음 단계가 받는 것)을 돌려준다. */
    private static HttpServletRequest filtered(String contentType, String body) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/users/me");
        if (contentType != null) {
            request.setContentType(contentType);
        }
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        new JsonBodyFilter().doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set((HttpServletRequest) req));
        return seen.get();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "   ", "{} {}", "{\"a\":1} x", "nul"})
    void python_json_loads_rejects_these(String body) throws Exception {
        assertThat(JsonBodyFilter.hasSyntaxError(filtered("application/json", body))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "[]", "null", "{\"a\":NaN}", "{\"a\":-Infinity}", " {\"a\":1} "})
    void python_json_loads_accepts_these(String body) throws Exception {
        assertThat(JsonBodyFilter.hasSyntaxError(filtered("application/json", body))).isFalse();
    }

    @Test
    void non_json_content_types_are_not_checked() throws Exception {
        assertThat(JsonBodyFilter.hasSyntaxError(filtered("text/plain", "{"))).isFalse();
        assertThat(JsonBodyFilter.hasSyntaxError(filtered(null, "{"))).isFalse();
    }

    @Test
    void body_can_still_be_read_after_the_check() throws Exception {
        HttpServletRequest request = filtered("application/merge-patch+json; charset=utf-8", "{\"a\":\"든든\"}");
        assertThat(JsonBodyFilter.hasSyntaxError(request)).isFalse();
        assertThat(new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("{\"a\":\"든든\"}");
        assertThat(request.getReader().readLine()).isEqualTo("{\"a\":\"든든\"}");
    }

    /** 다음 단계가 받은 요청. */
    private static HttpServletRequest pass(MockHttpServletRequest request) throws Exception {
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        new JsonBodyFilter().doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set((HttpServletRequest) req));
        return seen.get();
    }

    /** 상한을 넘는 문법 오류 본문 — 선검사를 했다면 true 가 나올 것. */
    private static byte[] oversized() {
        byte[] body = new byte[JsonBodyFilter.MAX_BUFFERED_BYTES + 10];
        java.util.Arrays.fill(body, (byte) ' ');
        body[0] = '{';
        body[body.length - 1] = 'x';
        return body;
    }

    @Test
    void known_length_over_the_cap_is_passed_through_untouched() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/users/me");
        request.setContentType("application/json");
        request.setContent(oversized());
        HttpServletRequest seen = pass(request);
        assertThat(seen).isSameAs(request);
        assertThat(JsonBodyFilter.hasSyntaxError(seen)).isFalse();
        assertThat(seen.getInputStream().readAllBytes()).isEqualTo(oversized());
    }

    @Test
    void chunked_body_over_the_cap_is_replayed_byte_for_byte() throws Exception {
        byte[] body = oversized();
        body[1] = (byte) 0xEA; // 경계 근처 아무 바이트나 섞어 순서가 보존되는지 본다
        body[JsonBodyFilter.MAX_BUFFERED_BYTES] = 'q';
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/users/me") {
            @Override
            public long getContentLengthLong() {
                return -1; // chunked
            }

            @Override
            public int getContentLength() {
                return -1;
            }
        };
        request.setContentType("application/json");
        request.setContent(body);
        HttpServletRequest seen = pass(request);
        assertThat(JsonBodyFilter.hasSyntaxError(seen)).isFalse(); // 선검사 건너뜀
        assertThat(seen.getInputStream().readAllBytes()).isEqualTo(body);
    }

    @Test
    void chunked_body_under_the_cap_is_still_checked() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/v1/users/me") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContentType("application/json");
        request.setContent("{".getBytes(StandardCharsets.UTF_8));
        assertThat(JsonBodyFilter.hasSyntaxError(pass(request))).isTrue();
    }

    @Test
    void non_api_paths_are_not_wrapped() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/health");
        request.setContentType("application/json");
        request.setContent("{".getBytes(StandardCharsets.UTF_8));
        HttpServletRequest seen = pass(request);
        assertThat(seen).isSameAs(request);
        assertThat(JsonBodyFilter.hasSyntaxError(seen)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "APPLICATION/JSON", "application/vnd.api+json", "application/json; charset=utf-8"})
    void json_like(String type) {
        assertThat(JsonBodyFilter.isJsonLike(type)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "text/json", "application/xml", "multipart/form-data; boundary=x", "@@"})
    void not_json_like(String type) {
        assertThat(JsonBodyFilter.isJsonLike(type)).isFalse();
    }
}
