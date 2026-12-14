package com.dundunjigi.be.core.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dundunjigi.be.core.config.AppProperties;
import com.dundunjigi.be.core.response.GlobalExceptionHandler;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class CurrentUserIdResolverTest {

    @RestController
    static class Probe {
        @GetMapping("/me")
        String me(@CurrentUserId UUID userId) {
            return userId.toString();
        }

        @GetMapping("/open")
        String open() {
            return "ok";
        }
    }

    private static MockMvc mvc(String appEnv) {
        return MockMvcBuilders.standaloneSetup(new Probe())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new CurrentUserIdResolver(new AppProperties(appEnv, "", "")))
                .build();
    }

    @Test
    void valid_header_becomes_the_user_id() throws Exception {
        mvc("local").perform(get("/me").header("X-User-Id", "11111111-1111-1111-1111-111111111111"))
                .andExpect(status().isOk())
                .andExpect(content().string("11111111-1111-1111-1111-111111111111"));
    }

    @Test
    void missing_header_is_unauthorized() throws Exception {
        mvc("local").perform(get("/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"UNAUTHORIZED","message":"X-User-Id 헤더가 필요합니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void malformed_header_is_unauthorized() throws Exception {
        mvc("local").perform(get("/me").header("X-User-Id", "not-a-uuid"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"UNAUTHORIZED","message":"X-User-Id 형식이 올바르지 않습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void production_refuses_the_seam_even_with_a_valid_header() throws Exception {
        mvc("production").perform(get("/me").header("X-User-Id", "11111111-1111-1111-1111-111111111111"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("""
                        {"success":false,"data":null,
                         "error":{"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다."}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void endpoints_without_the_parameter_do_not_need_the_header() throws Exception {
        mvc("production").perform(get("/open")).andExpect(status().isOk());
    }
}
