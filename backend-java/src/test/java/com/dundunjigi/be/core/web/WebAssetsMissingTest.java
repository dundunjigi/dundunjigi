package com.dundunjigi.be.core.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 웹 빌드가 없는 이미지({@code app} 단계) · 로컬 실행에는 {@code /web} 길 자체가 없다. */
@TestPropertySource(properties = "app.web-dir=build/no-such-web")
class WebAssetsMissingTest extends IntegrationTest {

    @Autowired MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/web", "/web/", "/web/index.html"})
    void webIsNotServed(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }
}
