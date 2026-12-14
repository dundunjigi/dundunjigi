package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.WebBuildFixture;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code /web} 평가용 웹 — Python {@code main.mount_web}(Starlette {@code StaticFiles(html=True)}) 의 답(녹화)과 비교한다. */
class WebContractTest extends ContractTest {

    static Stream<String> names() {
        return WebBuildFixture.FILES.keySet().stream()
                .filter(name -> !name.endsWith(".otf") && !name.endsWith(".ttf"));
    }

    @ParameterizedTest
    @MethodSource("names")
    void sameBytesAndHeaders(String name) {
        var py = pythonRaw("GET", "/web/" + name, Map.of());
        var jv = javaRaw("GET", "/web/" + name, Map.of());

        assertThat(py.status()).isEqualTo(200);
        assertThat(jv.status()).isEqualTo(200);
        assertThat(jv.body()).isEqualTo(py.body());
        assertThat(contentType(jv)).isEqualTo(contentType(py));
        assertThat(jv.header("cache-control")).isEqualTo(py.header("cache-control"))
                .hasValue("no-cache");
    }

    /** 글꼴은 Python 이미지의 {@code mimetypes} 가 몰라 octet-stream 이다. 브라우저는 상관없다 — README 의도된 차이. */
    @ParameterizedTest
    @ValueSource(strings = {"otf", "ttf"})
    void fontsAreSentAsFonts(String extension) {
        String path = "/web/assets/fonts/" + (extension.equals("otf") ? "MaterialIcons.otf" : "Pretendard.ttf");

        assertThat(contentType(pythonOnlyRaw("GET", path, Map.of()))).isEqualTo("application/octet-stream");
        assertThat(contentType(javaRaw("GET", path, Map.of()))).isEqualTo("font/" + extension);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/", "/web/index.html", "/web/main.dart.js"})
    void headAndRevalidationMatch(String path) {
        var py = pythonRaw("HEAD", path, Map.of());
        var jv = javaRaw("HEAD", path, Map.of());

        assertThat(jv.status()).isEqualTo(py.status()).isEqualTo(200);
        assertThat(contentType(jv)).isEqualTo(contentType(py));
        for (String header : new String[] {"content-length", "cache-control"}) {
            assertThat(jv.header(header)).as(header).isEqualTo(py.header(header));
        }
        List<Map.Entry<String, RawSend>> sides = List.of(Map.entry("python", this::pythonRaw), Map.entry("java", this::javaRaw));
        for (var side : sides) {
            String etag = side.getValue().send("GET", path, Map.of()).header("etag").orElseThrow();
            var again = side.getValue().send("GET", path, Map.of("If-None-Match", etag));
            assertThat(again.status()).as(side.getKey()).isEqualTo(304);
            assertThat(again.header("cache-control")).as(side.getKey()).hasValue("no-cache");
            assertThat(again.body()).as(side.getKey()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web", "/web?k=demo&x=%20y"})
    void withoutSlashRedirectsKeepingTheQuery(String path) {
        var py = pythonRaw("GET", path, Map.of());
        var jv = javaRaw("GET", path, Map.of());

        assertThat(jv.status()).isEqualTo(py.status()).isEqualTo(307);
        // Location 은 서버 주소를 뗀 경로로 담긴다 (ContractTest.Raw)
        assertThat(jv.header("location").orElseThrow()).isEqualTo(py.header("location").orElseThrow());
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

    /** {@code ;} 뒤 공백만 다르다 (Starlette {@code text/html; charset=utf-8}). */
    private static String contentType(Raw response) {
        return response.header("content-type").orElseThrow().replace("; ", ";");
    }

    @FunctionalInterface
    private interface RawSend {
        Raw send(String method, String path, Map<String, String> headers);
    }
}
