package com.dundunjigi.be.support;

import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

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
                    // 테스트 이미지(PythonBackendImage)에는 CMD 가 없다 — backend/Dockerfile 의 기본 CMD 와 같게 준다
                    .withCommand("uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000")
                    .waitingFor(Wait.forHttp("/health/ready").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)));
            // main.mount_web 은 기동할 때 폴더가 있어야 /web 을 연다 — 띄우기 전에 넣는다
            WebBuildFixture.FILES.forEach((name, data) ->
                    container.withCopyToContainer(Transferable.of(data), "/srv/web/" + name));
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
            AlembicPostgres.stopOnExit(container); // Ryuk 없이(Windows) 돌려도 컨테이너가 남지 않게
        }
        return "http://" + api.getHost() + ":" + api.getMappedPort(8000);
    }

    /** Python 쪽 로컬 저장 폴더(이미지 WORKDIR {@code /srv} 의 {@code var/media})에 파일을 둔다. */
    public static synchronized void putMediaFile(String key, byte[] data) {
        baseUrl();
        api.copyFileToContainer(Transferable.of(data), "/srv/var/media/" + key);
    }
}
