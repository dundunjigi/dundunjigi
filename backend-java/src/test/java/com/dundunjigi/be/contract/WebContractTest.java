package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonApi;
import com.dundunjigi.be.support.WebBuildFixture;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

/** {@code /web} 평가용 웹 — Python {@code main.mount_web}(Starlette {@code StaticFiles(html=True)}) 와 비교한다. */
class WebContractTest extends ContractTest {

    @LocalServerPort
    int serverPort;

    static Stream<String> names() {
        return WebBuildFixture.FILES.keySet().stream()
                .filter(name -> !name.endsWith(".otf") && !name.endsWith(".ttf"));
    }

    @ParameterizedTest
    @MethodSource("names")
    void sameBytesAndHeaders(String name) {
        var py = send(PythonApi.baseUrl(), "GET", "/web/" + name, Map.of());
        var jv = send(java(), "GET", "/web/" + name, Map.of());

        assertThat(py.statusCode()).isEqualTo(200);
        assertThat(jv.statusCode()).isEqualTo(200);
        assertThat(jv.body()).isEqualTo(py.body());
        assertThat(contentType(jv)).isEqualTo(contentType(py));
        assertThat(jv.headers().firstValue("cache-control")).isEqualTo(py.headers().firstValue("cache-control"))
                .hasValue("no-cache");
    }

    /** 글꼴은 Python 이미지의 {@code mimetypes} 가 몰라 octet-stream 이다. 브라우저는 상관없다 — README 의도된 차이. */
    @ParameterizedTest
    @ValueSource(strings = {"otf", "ttf"})
    void fontsAreSentAsFonts(String extension) {
        String path = "/web/assets/fonts/" + (extension.equals("otf") ? "MaterialIcons.otf" : "Pretendard.ttf");

        assertThat(contentType(send(PythonApi.baseUrl(), "GET", path, Map.of()))).isEqualTo("application/octet-stream");
        assertThat(contentType(send(java(), "GET", path, Map.of()))).isEqualTo("font/" + extension);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/", "/web/index.html", "/web/main.dart.js"})
    void headAndRevalidationMatch(String path) {
        var py = send(PythonApi.baseUrl(), "HEAD", path, Map.of());
        var jv = send(java(), "HEAD", path, Map.of());

        assertThat(jv.statusCode()).isEqualTo(py.statusCode()).isEqualTo(200);
        assertThat(contentType(jv)).isEqualTo(contentType(py));
        for (String header : new String[] {"content-length", "cache-control"}) {
            assertThat(jv.headers().firstValue(header)).as(header).isEqualTo(py.headers().firstValue(header));
        }
        for (String base : new String[] {PythonApi.baseUrl(), java()}) {
            String etag = send(base, "GET", path, Map.of()).headers().firstValue("etag").orElseThrow();
            var again = send(base, "GET", path, Map.of("If-None-Match", etag));
            assertThat(again.statusCode()).as(base).isEqualTo(304);
            assertThat(again.headers().firstValue("cache-control")).as(base).hasValue("no-cache");
            assertThat(again.body()).as(base).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web", "/web?k=demo&x=%20y"})
    void withoutSlashRedirectsKeepingTheQuery(String path) {
        var py = send(PythonApi.baseUrl(), "GET", path, Map.of());
        var jv = send(java(), "GET", path, Map.of());

        assertThat(jv.statusCode()).isEqualTo(py.statusCode()).isEqualTo(307);
        assertThat(location(jv, java())).isEqualTo(location(py, PythonApi.baseUrl()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/missing.js", "/web/assets", "/web/assets/"})
    void missingFilesAndFoldersMatch(String path) {
        both("GET", path, Map.of(), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "OPTIONS"})
    void otherMethodsMatch(String method) {
        both(method, "/web/main.dart.js", Map.of(), null);
        both(method, "/web/missing.js", Map.of(), null);
        both(method, "/web/", Map.of(), null);
    }

    /** Starlette 은 메서드와 상관없이 {@code /web} 을 307 보낸다. Java 는 GET · HEAD 만 보낸다 — README 의도된 차이. */
    @ParameterizedTest
    @ValueSource(strings = {"POST", "OPTIONS"})
    void otherMethodsOnTheMountRoot(String method) {
        assertThat(python(method, "/web", Map.of(), null).status()).isEqualTo(307);
        assertThat(java(method, "/web", Map.of(), null).status()).isEqualTo(405);
    }

    private static String location(HttpResponse<byte[]> response, String base) {
        return URI.create(base + "/").resolve(response.headers().firstValue("location").orElseThrow()).toString()
                .substring(base.length());
    }

    /** {@code ;} 뒤 공백만 다르다 (Starlette {@code text/html; charset=utf-8}). */
    private static String contentType(HttpResponse<byte[]> response) {
        return response.headers().firstValue("content-type").orElseThrow().replace("; ", ";");
    }

    private String java() {
        return "http://localhost:" + serverPort;
    }

    private static HttpResponse<byte[]> send(String base, String method, String path, Map<String, String> headers) {
        var request = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        headers.forEach(request::header);
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
