package com.dundunjigi.be.core.response;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

class LoggablePathTest {

    @Test
    void hidesMediaKeys() {
        assertThat(GlobalExceptionHandler.loggablePath("/media/meals/abc.jpg")).isEqualTo("/media/**");
        assertThat(GlobalExceptionHandler.loggablePath("//media/meals/abc.jpg")).isEqualTo("/media/**");
        assertThat(GlobalExceptionHandler.loggablePath("/api/v1/meals")).isEqualTo("/api/v1/meals");
        assertThat(GlobalExceptionHandler.loggablePath("/mediation")).isEqualTo("/mediation");
    }

    /** Tomcat 은 이런 URI 도 풀어서 {@code /media} 로 서빙한다 — 원문만 보면 키가 남는다. */
    @ParameterizedTest
    @ValueSource(strings = {"/%6Dedia/meals/abc.jpg", "/./media/meals/abc.jpg", "/media;x/meals/abc.jpg",
        "/x/../media/meals/abc.jpg", "/x/%2e%2e/media/meals/abc.jpg", "/media%2Fmeals/abc.jpg",
        "/media/../meals/abc.jpg", "/%6Dedia/%zz/abc.jpg"})
    void hidesMediaKeysInVariantUris(String uri) {
        assertThat(GlobalExceptionHandler.loggablePath(uri)).isEqualTo("/media/**");
    }

    @Test
    void hidesTheKeyWheneverTheMediaHandlerMatched() {
        var request = new MockHttpServletRequest("GET", "/unrecognized/abc.jpg");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/media/**");

        assertThat(GlobalExceptionHandler.loggablePath(request)).isEqualTo("/media/**");
    }

    @Test
    void keepsOtherRequestPaths() {
        var request = new MockHttpServletRequest("GET", "/api/v1/meals");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/meals");

        assertThat(GlobalExceptionHandler.loggablePath(request)).isEqualTo("/api/v1/meals");
        assertThat(GlobalExceptionHandler.loggablePath("/api/%zz")).isEqualTo("/api/%zz");
    }
}
