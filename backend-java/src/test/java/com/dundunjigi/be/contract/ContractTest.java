package com.dundunjigi.be.contract;

import com.dundunjigi.be.contract.Exchange.Response;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.support.PythonApi;
import com.dundunjigi.be.support.WebBuildFixture;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * 같은 요청을 Python API(정본)와 Java API 에 보내 status · 본문이 계약상 같은지 본다 ({@link JsonShape}).
 * 두 앱은 같은 Postgres({@link AlembicPostgres})를 쓴다 — 한쪽이 만든 행을 다른 쪽이 읽는 교차 시나리오도 된다.
 *
 * <p>APP_VERSION · GIT_SHA 는 양쪽 다 비운다 (/health 의 version · sha 가 null 이어야 같다).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.version=", "app.git-sha="})
public abstract class ContractTest {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
        // 사진 등록(POST /meals multipart)이 쓰는 로컬 디스크. 작업 디렉터리(backend-java/var/media)를 더럽히지 않는다.
        // 모든 계약 클래스가 같은 값을 줘야 Spring 컨텍스트 하나를 같이 쓴다 — 그래서 여기(공통 부모)에 둔다.
        registry.add("storage.type", () -> "local");
        registry.add("storage.local-dir", () -> MEDIA_DIR.toString());
        registry.add("app.web-dir", () -> WEB_DIR.toString());
    }

    protected static final Path MEDIA_DIR = mediaDir();

    private static Path mediaDir() {
        try {
            return Files.createTempDirectory("contract-media");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final Path WEB_DIR = webDir();

    private static Path webDir() {
        try {
            Path directory = Files.createTempDirectory("contract-web");
            WebBuildFixture.writeTo(directory);
            return directory;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @LocalServerPort
    int port;

    /** 쪽마다 따로 갖는 자리표시자 값 ({@code {user}} 등). 경로 · 헤더 값 · 본문에서 치환한다. */
    public static final class Vars {
        final Map<String, String> python = new HashMap<>();
        final Map<String, String> java = new HashMap<>();

        public Vars put(String name, String py, String jv) {
            python.put(name, py);
            java.put(name, jv);
            return this;
        }
    }

    /** 양쪽에 같은 요청을 보내고 status · 본문을 비교한다. 다르면 양쪽 원문을 담아 실패. */
    protected Exchange both(String method, String path, Map<String, String> headers, String body, Vars vars) {
        return both(method, path, headers, bytes(body), vars, Set.of());
    }

    protected Exchange both(String method, String path, Map<String, String> headers, String body) {
        return both(method, path, headers, body, new Vars());
    }

    /**
     * 바이트 본문(multipart 등)으로 양쪽에 보낸다. 본문의 {@code {name}} 치환은 UTF-8 로 읽어 할 수 있을 때만 한다
     * (파일 바이트가 깨지지 않게 — {@link #sub(byte[], Map)}).
     *
     * @param skip 비교에서 뺄 JSON Pointer (예 {@code /data/nextCursor}) — 쪽마다 값이 다를 수밖에 없는 자리.
     *             양쪽 다 그 자리에 값이 있는지(키가 있는지)는 본다.
     */
    protected Exchange both(String method, String path, Map<String, String> headers, byte[] body, Vars vars,
            Set<String> skip) {
        Response py = send(PythonApi.baseUrl(), method, path, headers, body, vars.python);
        Response jv = send("http://localhost:" + port, method, path, headers, body, vars.java);
        List<String> diffs = new ArrayList<>();
        if (py.status() != jv.status()) {
            diffs.add("status python=" + py.status() + " java=" + jv.status());
        }
        JsonNode pyBody = py.body();
        JsonNode jvBody = jv.body();
        if (!skip.isEmpty()) {
            pyBody = pyBody.deepCopy();
            jvBody = jvBody.deepCopy();
            for (String pointer : skip) {
                boolean inPy = blank(pyBody, pointer);
                boolean inJv = blank(jvBody, pointer);
                if (inPy != inJv) {
                    diffs.add(pointer + ": 한쪽에만 있다 python=" + inPy + " java=" + inJv);
                }
            }
        }
        diffs.addAll(JsonShape.compare(pyBody, jvBody));
        if (!diffs.isEmpty()) {
            throw new AssertionError(method + " " + path + "\n  " + String.join("\n  ", diffs)
                    + "\n  python: " + py.status() + " " + py.raw()
                    + "\n  java:   " + jv.status() + " " + jv.raw());
        }
        return new Exchange(py, jv);
    }

    /**
     * pointer 자리 값을 {@code "<skipped>"} 로 바꾼다. 그 자리가 있었으면 true. null 은 그대로 둔다 — 한쪽만 null 인 차이는
     * 비교가 잡는다.
     */
    private static boolean blank(JsonNode root, String pointer) {
        int slash = pointer.lastIndexOf('/');
        JsonNode parent = slash <= 0 ? root : root.at(pointer.substring(0, slash));
        String last = pointer.substring(slash + 1).replace("~1", "/").replace("~0", "~");
        if (parent instanceof ObjectNode object && object.has(last)) {
            if (!object.get(last).isNull()) {
                object.put(last, "<skipped>");
            }
            return true;
        }
        if (parent instanceof ArrayNode array && last.chars().allMatch(Character::isDigit) && !last.isEmpty()
                && Integer.parseInt(last) < array.size()) {
            array.set(Integer.parseInt(last), StringNode.valueOf("<skipped>"));
            return true;
        }
        return false;
    }

    private static byte[] bytes(String body) {
        return body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    }

    /** Python 쪽에만 보낸다 (교차 시나리오용). */
    protected Response python(String method, String path, Map<String, String> headers, String body, Vars vars) {
        return send(PythonApi.baseUrl(), method, path, headers, bytes(body), vars.python);
    }

    protected Response pythonBytes(String method, String path, Map<String, String> headers, byte[] body, Vars vars) {
        return send(PythonApi.baseUrl(), method, path, headers, body, vars.python);
    }

    /** Java 쪽에만 보낸다 (교차 시나리오용). */
    protected Response java(String method, String path, Map<String, String> headers, String body, Vars vars) {
        return send("http://localhost:" + port, method, path, headers, bytes(body), vars.java);
    }

    protected Response javaBytes(String method, String path, Map<String, String> headers, byte[] body, Vars vars) {
        return send("http://localhost:" + port, method, path, headers, body, vars.java);
    }

    protected Response python(String method, String path, Map<String, String> headers, String body) {
        return python(method, path, headers, body, new Vars());
    }

    protected Response java(String method, String path, Map<String, String> headers, String body) {
        return java(method, path, headers, body, new Vars());
    }

    /** 헤더는 준 그대로 보낸다 — Content-Type 도 임의로 붙이지 않는다(없는 경우 자체가 비교 대상이다). */
    private static Response send(String base, String method, String path, Map<String, String> headers, byte[] body,
            Map<String, String> vars) {
        byte[] b = sub(body, vars);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + sub(path, vars)))
                .timeout(REQUEST_TIMEOUT)
                .method(method, b == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(b));
        Map<String, String> h = new LinkedHashMap<>();
        headers.forEach((name, value) -> h.put(name, sub(value, vars)));
        h.forEach(request::header);
        HttpResponse<String> response;
        // 요청마다 새 클라이언트(= 새 연결)를 쓴다. Python 이 500 을 내면 uvicorn 이 그 연결을 닫는데,
        // 연결을 풀에 두고 재사용하면 다음 POST 가 닫힌 소켓에 나가 "header parser received no bytes" 로 깨진다
        // (JDK 는 POST 를 재시도하지 않는다). h2c 업그레이드 시도 없이 두 서버를 같은 조건으로 부르려고 HTTP/1.1 로 고정한다.
        try (HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build()) {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + base + path + " 요청 실패", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method + " " + base + path + " 요청 중단", e);
        }
        return new Response(response.statusCode(), parse(response.body()), response.body());
    }

    /** 빈 본문은 NullNode, JSON 이 아니면 원문 문자열 노드 — 양쪽을 같은 규칙으로 바꿔 비교가 차이를 잡게 한다. */
    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return NullNode.getInstance();
        }
        try {
            return JSON.readTree(raw);
        } catch (JacksonException e) {
            return StringNode.valueOf(raw);
        }
    }

    /**
     * 바이트 본문 치환. 본문이 UTF-8 로 그대로 되읽히고 {@code {} 를 품을 때만 문자열로 치환한다 — 이미지 바이트는 건드리지
     * 않는다. multipart 의 텍스트 필드에 자리표시자를 쓰려면 파일 파트에 {@code {} 가 섞이지 않게 둔다.
     */
    private static byte[] sub(byte[] body, Map<String, String> vars) {
        if (body == null || vars.isEmpty()) {
            return body;
        }
        String text = new String(body, StandardCharsets.UTF_8);
        if (!text.contains("{") || !java.util.Arrays.equals(text.getBytes(StandardCharsets.UTF_8), body)) {
            return body;
        }
        return sub(text, vars).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * {@code {name}} 을 vars 값으로 바꾼다. 없는 이름은 그대로 둔다 — 경로에 남으면 {@code URI.create} 가 예외를 던지고,
     * 헤더 · 본문에 남으면 그 글자 그대로 나간다.
     */
    private static String sub(String s, Map<String, String> vars) {
        if (s == null) {
            return null;
        }
        for (Map.Entry<String, String> v : vars.entrySet()) {
            s = s.replace("{" + v.getKey() + "}", v.getValue());
        }
        return s;
    }
}
