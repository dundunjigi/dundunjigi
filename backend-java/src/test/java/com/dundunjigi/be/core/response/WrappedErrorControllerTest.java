package com.dundunjigi.be.core.response;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 서블릿 컨테이너가 {@code /error} 로 넘길 때 싣는 요청 속성을 직접 넣어 본다. 실제 배선은 {@code ErrorWiringIntegrationTest}. */
class WrappedErrorControllerTest {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new WrappedErrorController())
            .addPlaceholderValue("server.error.path", "/error")
            .build();

    @Test
    void container_4xx_is_wrapped_with_status_code() throws Exception {
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 400))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"BAD_REQUEST","message":"Bad Request"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void container_404_is_not_found() throws Exception {
        mvc.perform(post("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"NOT_FOUND","message":"Not Found"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void container_5xx_keeps_status_but_hides_details() throws Exception {
        mvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 503)
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("weight=81.2")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    /** Python 에는 /error 경로가 없다 — 직접 부르면 없는 경로와 같다. */
    @Test
    void calling_error_directly_is_not_found() throws Exception {
        mvc.perform(get("/error"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"NOT_FOUND","message":"Not Found"}}
                        """, JsonCompareMode.STRICT));
    }
}
