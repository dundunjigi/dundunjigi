package com.dundunjigi.be.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.AlembicPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@code /web} — 평가용 Flutter 웹. 실제 서버로 본다(forward · redirect 는 MockMvc 가 끝까지 돌지 않는다). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebAssetsTest {

    private static final Path ROOT = temp();
    private static final Path WEB = ROOT.resolve("web");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
        try {
            Files.createDirectories(WEB.resolve("assets"));
            Files.writeString(WEB.resolve("index.html"), "<html>web</html>");
            Files.writeString(WEB.resolve("main.dart.js"), "console.log('web')");
            Files.writeString(ROOT.resolve("secret.txt"), "outside-secret");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        registry.add("app.web-dir", () -> WEB.toString());
    }

    @LocalServerPort
    int port;

    @Test
    void rootServesIndexHtml() {
        var response = send("/web/", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("<html>web</html>");
        assertThat(response.headers().firstValue("content-type").orElseThrow()).startsWith("text/html");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/", "/web/index.html", "/web/main.dart.js"})
    void filesAreRevalidatedEveryTime(String path) {
        var first = send(path, null);
        String etag = first.headers().firstValue("etag").orElseThrow();
        var again = send(path, etag);

        assertThat(first.headers().firstValue("cache-control")).hasValue("no-cache");
        assertThat(again.statusCode()).isEqualTo(304);
        assertThat(again.headers().firstValue("cache-control")).hasValue("no-cache");
        assertThat(again.body()).isEmpty();
    }

    /** 롤백하면 파일 시각이 더 이르다 — ETag 로 판정하므로 새로 받아야 한다. */
    @Test
    void anOlderFileFromARollbackIsSentAgain() throws IOException {
        Path file = WEB.resolve("rollback.js");
        Files.writeString(file, "new");
        String etag = send("/web/rollback.js", null).headers().firstValue("etag").orElseThrow();
        Files.writeString(file, "old");
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2020-01-01T00:00:00Z")));

        var response = send("/web/rollback.js", etag);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("old");
    }

    @Test
    void withoutSlashRedirectsToTheWebRoot() {
        var response = send("/web", null);

        assertThat(response.statusCode()).isEqualTo(307);
        assertThat(response.headers().firstValue("location").orElseThrow()).endsWith("/web/");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/missing.js", "/web/assets", "/web/assets/", "/web/%2e%2e/secret.txt",
        "/web/..%2fsecret.txt", "/web/..%5csecret.txt"})
    void missingFoldersAndEscapesAreNotServed(String path) {
        var response = send(path, null);

        assertThat(response.statusCode()).isIn(400, 404);
        assertThat(response.body()).doesNotContain("outside-secret");
    }

    /** Caddy 없이 평가 링크({@code ?k=})로 들어와도 쿼리가 남아야 한다. */
    @Test
    void theRedirectKeepsTheQuery() {
        var response = send("/web?k=demo", null);

        assertThat(response.headers().firstValue("location").orElseThrow()).endsWith("/web/?k=demo");
    }

    @Test
    void otherPathsAreLeftAlone() {
        assertThat(send("/health", null).body()).contains("\"status\":\"ok\"");
    }

    private HttpResponse<String> send(String path, String ifNoneMatch) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch);
        }
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Path temp() {
        try {
            return Files.createTempDirectory("web-assets");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
