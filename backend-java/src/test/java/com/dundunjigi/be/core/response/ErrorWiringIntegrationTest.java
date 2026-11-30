package com.dundunjigi.be.core.response;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dundunjigi.be.support.AlembicPostgres;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 실제 서블릿 컨테이너에서 컨트롤러 밖의 오류가 Boot 기본 JSON 이 아니라 공통 래퍼로 나가는지 본다.
 * MockMvc 는 {@code /error} 로 넘기는 단계(error dispatch)를 하지 않아서 실제 포트로 띄운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ErrorWiringIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
    }

    @TestConfiguration
    static class FailingFilters {
        @Bean
        FilterRegistrationBean<Filter> throwingFilter() {
            FilterRegistrationBean<Filter> bean = new FilterRegistrationBean<>((req, res, chain) -> {
                throw new IllegalStateException("weight=81.2");
            });
            bean.addUrlPatterns("/__test/throw");
            return bean;
        }

        @Bean
        FilterRegistrationBean<Filter> sendErrorFilter() {
            FilterRegistrationBean<Filter> bean = new FilterRegistrationBean<>((req, res, chain) ->
                    ((HttpServletResponse) res).sendError(400));
            bean.addUrlPatterns("/__test/send-error");
            return bean;
        }
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void filter_exception_is_wrapped_as_internal_error() throws Exception {
        HttpResponse<String> response = get("/__test/throw");
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.body()).isEqualTo(
                "{\"success\":false,\"data\":null,\"error\":{\"code\":\"INTERNAL_ERROR\",\"message\":\"서버 오류가 발생했습니다.\"}}");
    }

    /** Tomcat 도 우리 컨트롤러도 예외 메시지(요청 값이 섞일 수 있다)를 남기지 않는다. 클래스 이름은 남는다. */
    @Test
    void filter_exception_message_is_not_logged_anywhere() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        try {
            get("/__test/throw");
        } finally {
            root.detachAppender(appender);
        }
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("IllegalStateException"))
                .noneMatch(m -> m.contains("weight=81.2"));
        assertThat(appender.list).allMatch(e -> e.getThrowableProxy() == null);
    }

    @Test
    void send_error_is_wrapped_with_its_status() throws Exception {
        HttpResponse<String> response = get("/__test/send-error");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).isEqualTo(
                "{\"success\":false,\"data\":null,\"error\":{\"code\":\"BAD_REQUEST\",\"message\":\"Bad Request\"}}");
    }

    @Test
    void unknown_path_is_wrapped_not_found() throws Exception {
        HttpResponse<String> response = get("/no-such-path");
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("\"code\":\"NOT_FOUND\"").contains("\"success\":false");
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
