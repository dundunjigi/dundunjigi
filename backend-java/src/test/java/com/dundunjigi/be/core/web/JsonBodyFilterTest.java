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
