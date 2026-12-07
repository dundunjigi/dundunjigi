package com.dundunjigi.be.core.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dundunjigi.be.core.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class HealthControllerTest {

    /** DB 에 닿지 않는 JdbcTemplate. */
    private static final JdbcTemplate DOWN = new JdbcTemplate() {
        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType) {
            throw new CannotGetJdbcConnectionException("down");
        }
    };

    private static MockMvc mvc(AppProperties app, JdbcTemplate jdbc) {
        return MockMvcBuilders.standaloneSetup(new HealthController(jdbc, app)).build();
    }

    @Test
    void health_reports_null_build_info_when_empty() throws Exception {
        mvc(new AppProperties("local", "", ""), DOWN).perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"ok\",\"version\":null,\"sha\":null}", JsonCompareMode.STRICT));
    }

    @Test
    void health_reports_full_sha_and_version() throws Exception {
        String sha = "0123456789abcdef0123456789abcdef01234567";
        mvc(new AppProperties("local", "v2026.11.30", sha), DOWN).perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(content().json(
                        "{\"status\":\"ok\",\"version\":\"v2026.11.30\",\"sha\":\"" + sha + "\"}", JsonCompareMode.STRICT));
    }

    @Test
    void ready_is_503_when_db_is_unreachable() throws Exception {
        mvc(new AppProperties("local", "", ""), DOWN).perform(get("/health/ready"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"status\":\"unavailable\"}", JsonCompareMode.STRICT));
    }
}
