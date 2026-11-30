package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.core.auth.CurrentUserIdResolver;
import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

@TestPropertySource(properties = {"app.env=local", "SERVER_PORT=18099"})
class AppWiringIntegrationTest extends IntegrationTest {

    @Autowired
    AppProperties app;

    @Autowired
    RequestMappingHandlerAdapter adapter;

    @Autowired
    Environment env;

    @Test
    void app_properties_bind() {
        assertThat(app.env()).isEqualTo("local");
    }

    @Test
    void current_user_id_resolver_is_registered() {
        assertThat(adapter.getArgumentResolvers()).anyMatch(CurrentUserIdResolver.class::isInstance);
    }

    @Test
    void server_port_placeholder_resolves_from_non_os_env_source() {
        assertThat(env.getProperty("server.port")).isEqualTo("18099");
    }
}
