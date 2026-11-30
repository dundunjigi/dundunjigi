package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.core.auth.CurrentUserIdResolver;
import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

@TestPropertySource(properties = "app.env=local")
class AppWiringIntegrationTest extends IntegrationTest {

    @Autowired
    AppProperties app;

    @Autowired
    RequestMappingHandlerAdapter adapter;

    @Test
    void app_properties_bind() {
        assertThat(app.env()).isEqualTo("local");
    }

    @Test
    void current_user_id_resolver_is_registered() {
        assertThat(adapter.getArgumentResolvers()).anyMatch(CurrentUserIdResolver.class::isInstance);
    }
}
