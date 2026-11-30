package com.dundunjigi.be.contract;

import com.dundunjigi.be.contract.Exchange.Response;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.support.PythonApi;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;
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
        Response py = python(method, path, headers, body, vars);
        Response jv = java(method, path, headers, body, vars);
        List<String> diffs = new ArrayList<>();
        if (py.status() != jv.status()) {
            diffs.add("status python=" + py.status() + " java=" + jv.status());
        }
        diffs.addAll(JsonShape.compare(py.body(), jv.body()));
        if (!diffs.isEmpty()) {
            throw new AssertionError(method + " " + path + "\n  " + String.join("\n  ", diffs)
                    + "\n  python: " + py.status() + " " + py.raw()
                    + "\n  java:   " + jv.status() + " " + jv.raw());
        }
        return new Exchange(py, jv);
    }

    protected Exchange both(String method, String path, Map<String, String> headers, String body) {
        return both(method, path, headers, body, new Vars());
    }

    /** Python 쪽에만 보낸다 (교차 시나리오용). */
    protected Response python(String method, String path, Map<String, String> headers, String body, Vars vars) {
        return send(PythonApi.baseUrl(), method, path, headers, body, vars.python);
    }

    /** Java 쪽에만 보낸다 (교차 시나리오용). */
    protected Response java(String method, String path, Map<String, String> headers, String body, Vars vars) {
        return send("http://localhost:" + port, method, path, headers, body, vars.java);
    }

    protected Response python(String method, String path, Map<String, String> headers, String body) {
        return python(method, path, headers, body, new Vars());
    }

    protected Response java(String method, String path, Map<String, String> headers, String body) {
        return java(method, path, headers, body, new Vars());
    }

    /** 헤더는 준 그대로 보낸다 — Content-Type 도 임의로 붙이지 않는다(없는 경우 자체가 비교 대상이다). */
    private static Response send(String base, String method, String path, Map<String, String> headers, String body,
            Map<String, String> vars) {
        String b = sub(body, vars);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + sub(path, vars)))
                .timeout(REQUEST_TIMEOUT)
                .method(method, b == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(b));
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
