package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.PythonApi;
import com.dundunjigi.be.support.recording.Recordings;
import com.dundunjigi.be.support.recording.Recordings.Mode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code /media} 정적 파일 — Python Starlette {@code StaticFiles} 의 답(녹화)과 비교한다. 파일 이름은 실행마다 다르다. */
class MediaContractTest extends ContractTest {

    private static final String NAME = UUID.randomUUID().toString();
    private static final byte[] DATA = "0123456789-media-bytes".getBytes(StandardCharsets.US_ASCII);

    @BeforeAll
    static void files() throws IOException {
        for (String extension : new String[] {"jpg", "png", "webp"}) {
            String key = "meals/" + NAME + "." + extension;
            Path file = MEDIA_DIR.resolve(key);
            Files.createDirectories(file.getParent());
            Files.write(file, DATA);
            if (Recordings.mode() == Mode.PYTHON) {
                PythonApi.putMediaFile(key, DATA);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp"})
    void sameBytesAndContentType(String extension) {
        String path = "/media/meals/" + NAME + "." + extension;
        var py = pythonRaw("GET", path, Map.of());
        var jv = javaRaw("GET", path, Map.of());

        assertThat(py.status()).isEqualTo(200);
        assertThat(jv.status()).isEqualTo(200);
        assertThat(jv.body()).isEqualTo(py.body()).isEqualTo(DATA);
        assertThat(jv.header("content-type")).isEqualTo(py.header("content-type"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "webp"})
    void headSendsTheSameLengthAndNoBody(String extension) {
        String path = "/media/meals/" + NAME + "." + extension;
        var py = pythonRaw("HEAD", path, Map.of());
        var jv = javaRaw("HEAD", path, Map.of());

        assertThat(jv.status()).isEqualTo(py.status()).isEqualTo(200);
        for (String header : new String[] {"content-type", "content-length"}) {
            assertThat(jv.header(header)).as(header).isEqualTo(py.header(header));
        }
        assertThat(jv.body()).isEmpty();
    }

    @Test
    void unchangedFileIsNotSentAgain() {
        String path = "/media/meals/" + NAME + ".jpg";
        List<Map.Entry<String, RawSend>> sides = List.of(Map.entry("python", this::pythonRaw), Map.entry("java", this::javaRaw));
        for (var side : sides) {
            String etag = side.getValue().send("GET", path, Map.of()).header("etag").orElseThrow();
            var again = side.getValue().send("GET", path, Map.of("If-None-Match", etag));
            assertThat(again.status()).as(side.getKey()).isEqualTo(304);
            assertThat(again.body()).as(side.getKey()).isEmpty();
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
        var py = pythonRaw("GET", path, Map.of("Range", "bytes=2-4"));
        var jv = javaRaw("GET", path, Map.of("Range", "bytes=2-4"));

        assertThat(jv.status()).isEqualTo(py.status()).isEqualTo(206);
        assertThat(jv.body()).isEqualTo(py.body());
        for (String header : new String[] {"content-type", "content-range"}) {
            assertThat(jv.header(header)).as(header).isEqualTo(py.header(header));
        }
    }

    @FunctionalInterface
    private interface RawSend {
        Raw send(String method, String path, Map<String, String> headers);
    }
}
