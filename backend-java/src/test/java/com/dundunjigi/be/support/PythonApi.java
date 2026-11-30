package com.dundunjigi.be.support;

import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * Python BE(uvicorn)를 {@link AlembicPostgres} 와 같은 DB 에 붙여 띄운다. 계약 비교 테스트의 정본 쪽. JVM 당 한 번.
 *
 * <p>APP_VERSION · GIT_SHA 는 주지 않는다 — /health 의 version · sha 가 양쪽 모두 null 이어야 비교가 된다.
 */
public final class PythonApi {

    private static GenericContainer<?> api;

    private PythonApi() {}

    public static synchronized String baseUrl() {
        if (api == null) {
            AlembicPostgres.ensureStarted(); // 스키마가 생긴 뒤에 띄운다
            GenericContainer<?> container = new GenericContainer<>(PythonBackendImage.get())
                    .withNetwork(AlembicPostgres.network())
                    .withEnv("DB_URL", "db:5432/" + AlembicPostgres.databaseName())
                    .withEnv("DB_USER", AlembicPostgres.username())
                    .withEnv("DB_PASSWORD", AlembicPostgres.password())
                    .withEnv("APP_ENV", "local")
                    .withExposedPorts(8000)
                    // uvicorn 기본(5초)이면 테스트 클라이언트가 재사용하려던 유휴 연결을 서버가 먼저 닫는다 — 길게 둔다
                    .withCommand("uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000",
                            "--timeout-keep-alive", "600")
                    .waitingFor(Wait.forHttp("/health/ready").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)));
            long started = System.nanoTime();
            try {
                container.start();
            } catch (RuntimeException e) {
                // 기동 실패 원인(import 오류 · DB 접속)은 컨테이너 로그에만 있다
                String logs = container.getContainerId() == null ? "" : container.getLogs();
                container.stop();
                throw new IllegalStateException("Python API 가 뜨지 않았다\n" + logs, e);
            }
            System.out.printf("PythonApi 기동 %.1fs%n", (System.nanoTime() - started) / 1e9);
            api = container;
        }
        return "http://" + api.getHost() + ":" + api.getMappedPort(8000);
    }
}
