package com.dundunjigi.be.core.response;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LoggablePathTest {

    @Test
    void hidesMediaKeys() {
        assertThat(GlobalExceptionHandler.loggablePath("/media/meals/abc.jpg")).isEqualTo("/media/**");
        assertThat(GlobalExceptionHandler.loggablePath("//media/meals/abc.jpg")).isEqualTo("/media/**");
        assertThat(GlobalExceptionHandler.loggablePath("/api/v1/meals")).isEqualTo("/api/v1/meals");
        assertThat(GlobalExceptionHandler.loggablePath("/mediation")).isEqualTo("/mediation");
    }
}
