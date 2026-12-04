package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.dundunjigi.be.support.AlembicPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 폴더 밖 파일을 내주지 않고, 거절한 요청의 키를 로그에 남기지 않는다. 경로를 고치지 않는 소켓으로 보낸다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class MediaServingTest {

    private static final String SECRET = "outside-secret-content";
    private static final String MARKER = "mkr9f3a";
    private static final Path ROOT = temp();
    private static final Path MEDIA = ROOT.resolve("media");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
        registry.add("storage.type", () -> "local");
        registry.add("storage.local-dir", () -> MEDIA.toString());
    }

    @LocalServerPort
    int port;

    @BeforeAll
    static void files() throws IOException {
        Files.createDirectories(MEDIA.resolve("meals"));
        Files.writeString(MEDIA.resolve("meals/a.jpg"), "inside");
        Files.writeString(ROOT.resolve("secret.txt"), SECRET);
    }

    @Test
    void servesAFileInsideTheFolder() {
        assertThat(get("/media/meals/a.jpg")).startsWith("HTTP/1.1 200").endsWith("inside");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/media/../secret.txt", "/media/meals/../../secret.txt", "/media/%2e%2e/secret.txt",
        "/media/..%2fsecret.txt", "/media/%2e%2e%2fsecret.txt", "/media/..%5csecret.txt",
        "/media/..\\secret.txt", "/media/%252e%252e/secret.txt", "/media//secret.txt",
        "/media/meals/%00a.jpg"})
    void neverServesOutsideTheFolder(String path) {
        String response = get(path);

        assertThat(response).doesNotContain(SECRET);
        assertThat(response).containsPattern("^HTTP/1\\.1 (400|404)");
    }

    @Test
    void doesNotFollowALinkThatLeavesTheFolder() {
        try {
            Files.createSymbolicLink(MEDIA.resolve("meals/link.jpg"), ROOT.resolve("secret.txt"));
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "심볼릭 링크를 만들 수 없는 환경 (Windows 일반 권한)");
        }
        assertThat(get("/media/meals/link.jpg")).startsWith("HTTP/1.1 404").doesNotContain(SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/media/meals/" + MARKER + ".jpg", "/media/../" + MARKER, "/media/%2e%2e/" + MARKER,
        "/media/meals/%00" + MARKER, "/media/..%5c" + MARKER,
        "/media/meals/" + MARKER + "|.jpg"})
    void rejectedKeysAreNotLogged(String path, CapturedOutput output) {
        get(path);

        assertThat(output.getAll()).doesNotContain(MARKER);
    }

    private String get(String path) {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path temp() {
        try {
            return Files.createTempDirectory("media-serving");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
