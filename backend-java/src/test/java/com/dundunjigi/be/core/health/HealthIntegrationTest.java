package com.dundunjigi.be.core.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

class HealthIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void ready_reaches_the_real_database() throws Exception {
        mvc.perform(get("/health/ready"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"ok\"}", JsonCompareMode.STRICT));
    }

    @Test
    void unknown_path_is_wrapped_as_not_found() throws Exception {
        mvc.perform(get("/api/v1/nope"))
                .andExpect(status().isNotFound())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"NOT_FOUND","message":"Not Found"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void wrong_method_is_wrapped_as_bad_request() throws Exception {
        mvc.perform(delete("/health"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().json("""
                        {"success":false,"data":null,"error":{"code":"BAD_REQUEST","message":"Method Not Allowed"}}
                        """, JsonCompareMode.STRICT));
    }
}
