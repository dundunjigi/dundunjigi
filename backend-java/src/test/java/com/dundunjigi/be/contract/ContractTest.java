package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.contract.Exchange.Response;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.support.PythonApi;
import com.dundunjigi.be.support.WebBuildFixture;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import com.dundunjigi.be.support.recording.Recordings.Mode;
import com.dundunjigi.be.support.recording.ReplayClockConfig;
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
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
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
 * 같은 요청에 대한 Python API(정본)의 답과 Java API 의 답이 status · 본문에서 계약상 같은지 본다 ({@link JsonShape}).
 * Python 의 답은 녹화에서 온다 ({@link Recordings}) — {@code -Precordings=python} 일 때만 Python API 를 띄워 같은
 * Postgres({@link AlembicPostgres})에 붙이고 그 답을 적는다. 재생에서는 Java 의 시계가 녹화한 시각에서 흐른다
 * ({@link ReplayClockConfig}).
 *
 * <p>쪽마다 DB 를 읽던 곳은 {@link #sides} · {@link #sameAsPython} · {@link #eachSide} 를 쓴다 — Python 사용자의 행은
 * 녹화할 때만 있다.
 *
 * <p>APP_VERSION · GIT_SHA 는 양쪽 다 비운다 (/health 의 version · sha 가 null 이어야 같다).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.version=", "app.git-sha="})
@ExtendWith(RecordingExtension.class)
@Import(ReplayClockConfig.class)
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

    /** DB 에 손댈 쪽. Python 을 부르지 않는 모드에서는 Python 사용자의 행이 없다. */
    protected static List<Map<String, String>> sides(Vars v) {
        return Recordings.mode() == Mode.PYTHON ? List.of(v.python, v.java) : List.of(v.java);
    }

    /** Python 쪽 DB 에서 읽은 값. PYTHON 이면 읽어 적고, 재생이면 녹화한 값, 갱신이면 Java 쪽에서 읽는다. */
    protected static JsonNode pythonSide(String label, Vars v, Function<Map<String, String>, ?> read) {
        return Recordings.answer(label, Map.of(), () -> read.apply(v.python), () -> read.apply(v.java));
    }

    /** Java 쪽에서 읽은 값이 Python 쪽에서 읽은(녹화한) 값과 같다. */
    protected static <T> void sameAsPython(String label, Vars v, Function<Map<String, String>, T> read) {
        JsonNode java = Recordings.tree(read.apply(v.java));
        JsonNode python = pythonSide(label, v, read);
        assertThat(java).as(label).isEqualTo(python);
    }

    /**
     * 쪽마다 읽은 값 — [Python(녹화), Java]. 쪽마다 같은 단언을 하던 곳이 Python 쪽은 녹화한 값으로 같은 단언을 하게 한다.
     */
    protected static <T> List<T> eachSide(String label, Vars v, Function<Map<String, String>, T> read, Class<T> type) {
        T python = JSON.treeToValue(JSON.readTree(pythonSide(label, v, read).toString()), type);
        return java.util.Arrays.asList(python, read.apply(v.java));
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
        // Python 의 답은 녹화에서 온다. 갱신 모드에서는 Java 의 답을 Python 자리에 적는다
        Response sent = Recordings.mode() == Mode.UPDATE ? javaBytes(method, path, headers, body, vars) : null;
        Response py = response(Recordings.answer(label(method, path), request(path, headers, body),
                () -> wire(send(PythonApi.baseUrl(), method, path, headers, body, vars.python)), () -> wire(sent)));
        Response jv = sent != null ? sent : javaBytes(method, path, headers, body, vars);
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

    /**
     * Python 쪽에만 보낸 요청의 답 (의도된 차이 · 쪽마다 따로 보는 단언용). Java 로 갱신하지 않는다 — 녹화한 Python 의 답이
     * 그대로 남는다.
     */
    protected Response python(String method, String path, Map<String, String> headers, String body, Vars vars) {
        byte[] b = bytes(body);
        return response(Recordings.pythonOnly(label(method, path), request(path, headers, b),
                () -> wire(send(PythonApi.baseUrl(), method, path, headers, b, vars.python))));
    }

    /** 녹화 이름. 경로 안의 UUID(실행마다 다른 파일 이름 등)는 입력처럼 지운다. */
    // UUID 를 지우므로 이름 · 입력에 직접 쓴 서로 다른 UUID 끼리도 같아 보인다 — 어느 것인지는 호출 순서가 고정한다
    private static String label(String method, String path) {
        return method + " " + JsonShape.withoutUuids(path);
    }

    /** 녹화 입력. 자리표시자를 치환하기 전의 경로 · 헤더 · 본문이라 쪽마다 다른 id 가 들어가지 않는다. */
    private static Map<String, Object> request(String path, Map<String, String> headers, byte[] body) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("path", path);
        input.put("headers", new TreeMap<>(headers));
        input.put("body", describe(body));
        return input;
    }

    /** 본문을 녹화 입력으로. 작고 UTF-8 로 그대로 되읽히면 문자열, 아니면(이미지 · 큰 본문) 해시와 길이. */
    private static Object describe(byte[] body) {
        if (body == null) {
            return null;
        }
        String text = new String(body, StandardCharsets.UTF_8);
        if (body.length <= DESCRIBED_TEXT_LIMIT && java.util.Arrays.equals(text.getBytes(StandardCharsets.UTF_8), body)) {
            return text;
        }
        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("sha256", Recordings.sha256(body));
        digest.put("length", body.length);
        return digest;
    }

    private static final int DESCRIBED_TEXT_LIMIT = 16 * 1024;

    /** 녹화하는 응답 — status 와 받은 원문. */
    private static Map<String, Object> wire(Response r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.status());
        out.put("raw", r.raw());
        return out;
    }

    private static Response response(JsonNode recorded) {
        String raw = recorded.get("raw").isNull() ? null : recorded.get("raw").asString();
        return new Response(recorded.get("status").asInt(), parse(raw), raw);
    }

    // ── 정적 파일(/media · /web): 바이트 · 헤더까지 본다 ─────────────────

    /** 정적 파일 비교에서 보는 헤더. {@code location} 은 서버 주소를 뗀 경로다. */
    private static final List<String> RAW_HEADERS =
            List.of("content-type", "content-length", "content-range", "cache-control", "etag", "location");

    /** 정적 파일 응답 — status · 위 헤더(첫 값) · 본문 바이트. */
    public record Raw(int status, Map<String, String> headers, byte[] body) {
        public Optional<String> header(String name) {
            return Optional.ofNullable(headers.get(name));
        }
    }

    /** Java 에 보낸 정적 파일 요청. */
    protected Raw javaRaw(String method, String path, Map<String, String> headers) {
        String base = "http://localhost:" + port;
        return raw(sendRaw(base, method, path, headers), base);
    }

    /** Python 에 보낸 정적 파일 요청의 답(녹화). 갱신하면 Java 의 답이 적힌다. */
    protected Raw pythonRaw(String method, String path, Map<String, String> headers) {
        return raw(Recordings.answer(label(method, path), rawRequest(path, headers),
                () -> rawWire(pythonRawNow(method, path, headers)), () -> rawWire(javaRaw(method, path, headers))));
    }

    /** {@link #pythonRaw} 이지만 의도된 차이라 Java 로 갱신하지 않는다. */
    protected Raw pythonOnlyRaw(String method, String path, Map<String, String> headers) {
        return raw(Recordings.pythonOnly(label(method, path), rawRequest(path, headers),
                () -> rawWire(pythonRawNow(method, path, headers))));
    }

    private static Raw pythonRawNow(String method, String path, Map<String, String> headers) {
        String base = PythonApi.baseUrl();
        return raw(sendRaw(base, method, path, headers), base);
    }

    private static Map<String, Object> rawRequest(String path, Map<String, String> headers) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("path", path);
        input.put("headers", new TreeMap<>(headers));
        return input;
    }

    private static Map<String, Object> rawWire(Raw r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.status());
        out.put("headers", new TreeMap<>(r.headers()));
        out.put("body", Base64.getEncoder().encodeToString(r.body()));
        return out;
    }

    private static Raw raw(JsonNode recorded) {
        Map<String, String> headers = new LinkedHashMap<>();
        recorded.get("headers").properties().forEach(p -> headers.put(p.getKey(), p.getValue().asString()));
        return new Raw(recorded.get("status").asInt(), headers,
                Base64.getDecoder().decode(recorded.get("body").asString()));
    }

    private static Raw raw(HttpResponse<byte[]> response, String base) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : RAW_HEADERS) {
            response.headers().firstValue(name).ifPresent(value -> headers.put(name,
                    name.equals("location") ? location(value, base) : value));
        }
        return new Raw(response.statusCode(), headers, response.body());
    }

    /** 서버 주소를 기준으로 푼 Location 에서 서버 주소를 뗀다. */
    private static String location(String value, String base) {
        return URI.create(base + "/").resolve(value).toString().substring(base.length());
    }

    private static HttpResponse<byte[]> sendRaw(String base, String method, String path, Map<String, String> headers) {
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
