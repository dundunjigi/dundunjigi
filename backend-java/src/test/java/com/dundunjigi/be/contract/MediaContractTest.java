package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonApi;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;

/** {@code /media} 정적 파일 — Python Starlette {@code StaticFiles} 와 비교한다. */
class MediaContractTest extends ContractTest {

    private static final String NAME = UUID.randomUUID().toString();
    private static final byte[] DATA = "0123456789-media-bytes".getBytes(StandardCharsets.US_ASCII);

    @LocalServerPort
    int serverPort;

    @BeforeAll
    static void files() throws IOException {
        for (String extension : new String[] {"jpg", "png", "webp"}) {
            String key = "meals/" + NAME + "." + extension;
            Path file = MEDIA_DIR.resolve(key);
            Files.createDirectories(file.getParent());
            Files.write(file, DATA);
            PythonApi.putMediaFile(key, DATA);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp"})
    void sameBytesAndContentType(String extension) {
        String path = "/media/meals/" + NAME + "." + extension;
        var py = send(PythonApi.baseUrl(), "GET", path, Map.of());
        var jv = send(java(), "GET", path, Map.of());

        assertThat(py.statusCode()).isEqualTo(200);
        assertThat(jv.statusCode()).isEqualTo(200);
        assertThat(jv.body()).isEqualTo(py.body()).isEqualTo(DATA);
        assertThat(jv.headers().firstValue("content-type")).isEqualTo(py.headers().firstValue("content-type"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "webp"})
    void headSendsTheSameLengthAndNoBody(String extension) {
        String path = "/media/meals/" + NAME + "." + extension;
        var py = send(PythonApi.baseUrl(), "HEAD", path, Map.of());
        var jv = send(java(), "HEAD", path, Map.of());

        assertThat(jv.statusCode()).isEqualTo(py.statusCode()).isEqualTo(200);
        for (String header : new String[] {"content-type", "content-length"}) {
            assertThat(jv.headers().firstValue(header)).as(header).isEqualTo(py.headers().firstValue(header));
        }
        assertThat(jv.body()).isEmpty();
    }

    @Test
    void unchangedFileIsNotSentAgain() {
        String path = "/media/meals/" + NAME + ".jpg";
        for (String base : new String[] {PythonApi.baseUrl(), java()}) {
            String etag = send(base, "GET", path, Map.of()).headers().firstValue("etag").orElseThrow();
            var again = send(base, "GET", path, Map.of("If-None-Match", etag));
            assertThat(again.statusCode()).as(base).isEqualTo(304);
            assertThat(again.body()).as(base).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/media/meals/missing.jpg", "/media/meals", "/media/meals/", "/media/"})
    void missingFilesAndFoldersMatch(String path) {
        both("GET", path, Map.of(), null);
    }

    /** Starlette 은 {@code /media} 를 {@code /media/} 로 307 보낸다(그 뒤는 404). Java 는 바로 404 — README 의도된 차이. */
    @Test
    void mountRootWithoutSlash() {
        assertThat(python("GET", "/media", Map.of(), null).status()).isEqualTo(307);
        assertThat(java("GET", "/media", Map.of(), null).status()).isEqualTo(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "OPTIONS"})
    void otherMethodsOnAFileMatch(String method) {
        both(method, "/media/meals/" + NAME + ".jpg", Map.of(), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "OPTIONS", "DELETE"})
    void otherMethodsOnAMissingFileMatch(String method) {
        both(method, "/media/meals/missing.jpg", Map.of(), null);
    }

    /** 정적 파일 규칙이 파일 밖의 없는 경로까지 405 로 바꾸지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"POST", "OPTIONS"})
    void otherMethodsOnAnUnknownPathStayNotFound(String method) {
        both(method, "/nope", Map.of(), null);
    }

    /** 405 규칙은 {@code /media} · {@code /web} 에만 건다 — Boot 의 {@code /webjars/**} 처리기는 Python 처럼 404 다. */
    @ParameterizedTest
    @ValueSource(strings = {"POST", "OPTIONS"})
    void otherMethodsUnderWebjarsStayNotFound(String method) {
        both(method, "/webjars/nope.js", Map.of(), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "webp"})
    void partOfAFileMatches(String extension) {
        String path = "/media/meals/" + NAME + "." + extension;
        var py = send(PythonApi.baseUrl(), "GET", path, Map.of("Range", "bytes=2-4"));
        var jv = send(java(), "GET", path, Map.of("Range", "bytes=2-4"));

        assertThat(jv.statusCode()).isEqualTo(py.statusCode()).isEqualTo(206);
        assertThat(jv.body()).isEqualTo(py.body());
        for (String header : new String[] {"content-type", "content-range"}) {
            assertThat(jv.headers().firstValue(header)).as(header).isEqualTo(py.headers().firstValue(header));
        }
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
