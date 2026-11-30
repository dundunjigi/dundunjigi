package com.dundunjigi.be.core.response;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dundunjigi.be.core.error.ApiError;
import org.slf4j.LoggerFactory;
import com.dundunjigi.be.core.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

class GlobalExceptionHandlerTest {

    record Payload(int value) {}

    @RestController
    static class Probe {
        @GetMapping("/fine")
        ApiResponse<Payload> fine() {
            return ApiResponse.ok(new Payload(7));
        }

        @GetMapping("/warned")
        ApiResponse<Payload> warned() {
            return ApiResponse.okWithCode(new Payload(3), ErrorCode.LOW_CONFIDENCE, "인식 확신도가 낮습니다.");
        }

        @GetMapping("/missing")
        void missing() {
            throw new ApiError(ErrorCode.USER_NOT_FOUND, "사용자를 찾을 수 없습니다.", 404);
        }

        @PostMapping("/strict")
        void strict(@RequestBody Payload payload) {}

        @GetMapping("/http-error")
        void httpError() {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증이 필요합니다.");
        }

        @GetMapping("/teapot")
        void teapot() {
            throw new ResponseStatusException(HttpStatus.I_AM_A_TEAPOT);
        }

        @GetMapping("/unhandled")
        void unhandled() {
            throw new IllegalArgumentException("버그가 발생했습니다.");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Probe())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void success_is_wrapped_with_null_error() throws Exception {
        mvc.perform(get("/fine"))
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"success\":true,\"data\":{\"value\":7},\"error\":null}", JsonCompareMode.STRICT));
    }

    @Test
    void success_can_carry_a_domain_code_at_200() throws Exception {
        mvc.perform(get("/warned"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":{"value":3},
                         "error":{"code":"LOW_CONFIDENCE","message":"인식 확신도가 낮습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void api_error_is_wrapped_with_null_data() throws Exception {
        mvc.perform(get("/missing"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"USER_NOT_FOUND","message":"사용자를 찾을 수 없습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void request_validation_error_is_wrapped() throws Exception {
        mvc.perform(post("/strict").contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"일곱\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"VALIDATION_ERROR","message":"요청 형식이 올바르지 않습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void malformed_json_is_a_validation_error() throws Exception {
        mvc.perform(post("/strict").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void nonexistent_route_is_wrapped_as_not_found() throws Exception {
        mvc.perform(get("/nonexistent"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"NOT_FOUND","message":"Not Found"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void method_not_allowed_is_bad_request_not_validation_error() throws Exception {
        mvc.perform(delete("/fine"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"BAD_REQUEST","message":"Method Not Allowed"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void status_exception_keeps_status_and_reason() throws Exception {
        mvc.perform(get("/http-error"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"UNAUTHORIZED","message":"인증이 필요합니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void unmapped_4xx_is_bad_request() throws Exception {
        mvc.perform(get("/teapot"))
                .andExpect(status().is(418))
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @Test
    void unhandled_exception_log_has_class_names_but_not_the_message() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            mvc.perform(get("/unhandled"));
        } finally {
            logger.detachAppender(appender);
        }
        org.assertj.core.api.Assertions.assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        String logged = event.getFormattedMessage();
        org.assertj.core.api.Assertions.assertThat(logged).contains("IllegalArgumentException");
        org.assertj.core.api.Assertions.assertThat(logged).doesNotContain("버그가 발생했습니다.");
        org.assertj.core.api.Assertions.assertThat(event.getThrowableProxy()).isNull();
    }

    @Test
    void unhandled_exception_is_wrapped_and_sanitized()throws Exception {
        mvc.perform(get("/unhandled"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다."}}
                        """, JsonCompareMode.STRICT));
    }
}
