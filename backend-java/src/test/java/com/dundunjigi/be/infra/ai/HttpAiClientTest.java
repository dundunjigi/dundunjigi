package com.dundunjigi.be.infra.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.infra.queue.NonRetryableException;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HttpAiClientTest {
    private HttpServer server;
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<Headers> headers = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply = "{\"mealId\":\"m\",\"modelVersion\":\"v\",\"safetyStatus\":\"SAFE\",\"items\":[]}";
    private volatile long delayMs = 0;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/analyze-meal", ex -> {
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            headers.set(ex.getRequestHeaders());
            try { Thread.sleep(delayMs); } catch (InterruptedException ignored) {}
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); }

    private HttpAiClient client(double timeoutSec, String scenario) {
        return new HttpAiClient(new AiProperties("http://127.0.0.1:" + server.getAddress().getPort() + "/", timeoutSec, scenario));
    }

    @Test void postsJsonAndReturnsTheParsedBody() {
        Map<String, Object> out = client(5, "").analyzeMeal(Map.of("mealId", "m", "rawText", "김밥"));
        assertThat(out).containsEntry("safetyStatus", "SAFE");
        assertThat(body.get()).contains("\"rawText\":\"김밥\"");
        assertThat(headers.get().getFirst("Content-Type")).startsWith("application/json");
        assertThat(headers.get().containsKey("X-stub-scenario")).isFalse();
    }
    @Test void postsMealFeedbackToShortFeedback() {
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/short-feedback", exchange -> {
            request.set(exchange.getRequestMethod() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] json = "{\"body\":\"feedback\",\"safetyStatus\":\"SAFE\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, json.length);
            try (var output = exchange.getResponseBody()) {
                output.write(json);
            }
        });

        var result = client(5, "").shortFeedback(Map.of("scope", "MEAL"));

        assertThat(request.get()).isEqualTo("POST {\"scope\":\"MEAL\"}");
        assertThat(result).containsEntry("body", "feedback").containsEntry("safetyStatus", "SAFE");
    }
    @Test void postsLongFeedbackToLongFeedback() {
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/long-feedback", exchange -> {
            request.set(exchange.getRequestMethod() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] json = "{\"trendSummary\":\"trend\",\"safetyStatus\":\"SAFE\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, json.length);
            try (var output = exchange.getResponseBody()) {
                output.write(json);
            }
        });

        var result = client(5, "").longFeedback(Map.of("periodType", "WEEKLY"));

        assertThat(request.get()).isEqualTo("POST {\"periodType\":\"WEEKLY\"}");
        assertThat(result).containsEntry("trendSummary", "trend").containsEntry("safetyStatus", "SAFE");
    }
    @Test void postsChatToChat() {
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/chat", exchange -> {
            request.set(exchange.getRequestMethod() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] json = "{\"text\":\"answer\",\"safetyStatus\":\"SAFE\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, json.length);
            try (var output = exchange.getResponseBody()) {
                output.write(json);
            }
        });

        var result = client(5, "").chat(Map.of("text", "q"));

        assertThat(request.get()).isEqualTo("POST {\"text\":\"q\"}");
        assertThat(result).containsEntry("text", "answer").containsEntry("safetyStatus", "SAFE");
    }
    @Test void sendsHttp11WithoutH2cUpgrade() {
        // uvicorn 은 h2c 업그레이드 요청의 본문을 버린다 → 422
        client(5, "").analyzeMeal(Map.of("mealId", "m"));
        assertThat(headers.get().containsKey("Upgrade")).isFalse();
        assertThat(headers.get().containsKey("Http2-settings")).isFalse();
        assertThat(body.get()).contains("\"mealId\":\"m\"");
    }
    @Test void stubScenarioHeaderIsSentOnlyWhenSet() {
        client(5, "ai_timeout").analyzeMeal(Map.of());
        assertThat(headers.get().getFirst("X-Stub-Scenario")).isEqualTo("ai_timeout");
    }
    @ParameterizedTest @ValueSource(ints = {400, 401, 404, 422, 501})
    void permanentFailuresAreNonRetryable(int code) {
        status = code; reply = "{\"detail\":\"참치김밥\"}";
        assertThatThrownBy(() -> client(5, "").analyzeMeal(Map.of()))
                .isInstanceOf(AiRequestRejectedException.class)
                .hasMessage("AI 가 요청을 거부했다: " + code + " /analyze-meal")
                .hasMessageNotContaining("참치김밥");
    }
    @ParameterizedTest @ValueSource(ints = {408, 429, 500, 502, 503})
    void transientFailuresAreRetryable(int code) {
        status = code;
        assertThatThrownBy(() -> client(5, "").analyzeMeal(Map.of()))
                .isInstanceOf(AiUnavailableException.class)
                .isNotInstanceOf(NonRetryableException.class);
    }
    @Test void timeoutIsRetryable() {
        delayMs = 1500;
        assertThatThrownBy(() -> client(0.5, "").analyzeMeal(Map.of())).isInstanceOf(AiUnavailableException.class);
    }
    @Test void connectionRefusedIsRetryable() {
        server.stop(0);
        assertThatThrownBy(() -> client(1, "").analyzeMeal(Map.of())).isInstanceOf(AiUnavailableException.class);
    }
    @Test void nonJsonBodyIsRetryable() {
        reply = "<html>";
        assertThatThrownBy(() -> client(5, "").analyzeMeal(Map.of())).isInstanceOf(AiUnavailableException.class);
    }
    @Test void unknownFieldsAndNumbersAreKeptAsIs() {
        reply = "{\"x\":1.50,\"y\":null,\"z\":{\"k\":[1,2]}}";
        Map<String, Object> out = client(5, "").analyzeMeal(Map.of());
        assertThat(out.get("x")).isEqualTo(new BigDecimal("1.50"));
        assertThat(out).containsKey("y");
    }
}
