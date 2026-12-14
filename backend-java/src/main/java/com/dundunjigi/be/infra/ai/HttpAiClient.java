package com.dundunjigi.be.infra.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI Service HTTP 클라이언트 — Python {@code infra/ai.py::HttpAiClient}. 워커만 쓴다.
 * <p>전역 JsonMapper 를 쓰지 않는다: 그쪽은 요청 검증용이라 모르는 필드 · enum 을 거부한다 (설계 9절). 응답은 AI 계약을
 * 따라 바뀔 수 있고, 검증은 작업(`ResponseParser`)이 한다. 실수는 BigDecimal 로 읽는다 — Python Decimal(str(x)) 와 같은 값.
 */
@Component
public class HttpAiClient implements AiClient {
    private static final Set<Integer> TRANSIENT_CLIENT_ERRORS = Set.of(408, 429);
    private static final Set<Integer> PERMANENT_SERVER_ERRORS = Set.of(501);
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private final HttpClient http;
    private final String baseUrl;
    private final Duration timeout;
    private final String stubScenario;

    public HttpAiClient(AiProperties props) {
        this.baseUrl = props.serviceBaseUrl().replaceAll("/+$", "");
        this.timeout = Duration.ofMillis((long) (props.timeoutSec() * 1000));
        this.stubScenario = props.stubScenario() == null ? "" : props.stubScenario();
        // 기본값 HTTP/2 는 평문에서 `Upgrade: h2c` 를 보내고, uvicorn 은 그 요청의 본문을 버린다(→ 422). Python httpx 처럼 1.1 로 보낸다.
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
    }

    @Override
    public Map<String, Object> analyzeMeal(Map<String, Object> request) {
        return post("/analyze-meal", request);
    }

    @Override
    public Map<String, Object> shortFeedback(Map<String, Object> request) {
        return post("/short-feedback", request);
    }

    @Override
    public Map<String, Object> longFeedback(Map<String, Object> request) {
        return post("/long-feedback", request);
    }

    @Override
    public Map<String, Object> chat(Map<String, Object> request) {
        return post("/chat", request);
    }

    private Map<String, Object> post(String path, Map<String, Object> payload) {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload), StandardCharsets.UTF_8));
        if (!stubScenario.isEmpty()) req.header("X-Stub-Scenario", stubScenario);
        HttpResponse<String> res;
        try {
            res = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AiUnavailableException("AI 호출 실패: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiUnavailableException("AI 호출 중단: InterruptedException");
        }
        int code = res.statusCode();
        if ((code >= 400 && code < 500 && !TRANSIENT_CLIENT_ERRORS.contains(code)) || PERMANENT_SERVER_ERRORS.contains(code)) {
            throw new AiRequestRejectedException(code, path);
        }
        if (code < 200 || code >= 300) throw new AiUnavailableException("AI 응답 실패: " + code + " " + path);
        try {
            @SuppressWarnings("unchecked") Map<String, Object> body = JSON.readValue(res.body(), Map.class);
            return body;
        } catch (RuntimeException e) {
            throw new AiUnavailableException("AI 응답을 읽지 못했다: " + e.getClass().getSimpleName());
        }
    }
}
