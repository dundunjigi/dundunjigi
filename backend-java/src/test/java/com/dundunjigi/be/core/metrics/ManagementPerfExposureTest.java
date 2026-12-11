package com.dundunjigi.be.core.metrics;

import static com.dundunjigi.be.core.metrics.ManagementDefaultsTest.get;
import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.TestPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** perf compose 와 같은 노출. 지표 라벨에 이미지 키 · 경로 id 가 새지 않는다 (경로 템플릿만). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "management.endpoints.web.exposure.include=health,prometheus",
    "management.metrics.distribution.percentiles-histogram.http.server.requests=true",
    "storage.type=local"})
class ManagementPerfExposureTest {

    @TempDir static Path media;
    static final String KEY_MARKER = "perfkey7c1e";
    static final String MEAL_ID = "00000000-0000-0000-0000-0000000c0ffe";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestPostgres.register(r);
        r.add("storage.local-dir", () -> media.toString());
    }

    @LocalServerPort int port;
    @Value("${local.management.port}") int managementPort;

    @Test
    void prometheusShowsRouteTemplatesNotRawKeys() throws Exception {
        Files.createDirectories(media.resolve("meals"));
        Files.writeString(media.resolve("meals/" + KEY_MARKER + ".jpg"), "x");
        get(port, "/media/meals/" + KEY_MARKER + ".jpg");
        get(port, "/media/meals/" + KEY_MARKER + "-missing.jpg");
        get(port, "/api/v1/meals/" + MEAL_ID);

        String metrics = get(managementPort, "/actuator/prometheus").body();

        assertThat(metrics).contains("http_server_requests_seconds_bucket");
        assertThat(metrics).contains("uri=\"/media/**\"");
        assertThat(metrics).contains("uri=\"/api/v1/meals/{mealId}\"");
        assertThat(metrics).contains("hikaricp_connections_active");
        assertThat(metrics).doesNotContain(KEY_MARKER);
        assertThat(metrics).doesNotContain(MEAL_ID);
    }

    @Test
    void apiPortStillHasNoActuator() throws Exception {
        assertThat(get(port, "/actuator/prometheus").statusCode()).isEqualTo(404);
    }
}
