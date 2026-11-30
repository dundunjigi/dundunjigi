package com.dundunjigi.be.support;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 운영과 같은 스키마의 Postgres. 스키마는 Java 가 만들지 않고 Python backend 의 Alembic 이 만든다.
 * JVM 하나당 한 번 띄우고 Testcontainers 가 종료 시 정리한다.
 *
 * <p>Alembic 이미지는 {@code backend/Dockerfile} 의 {@code app} 단계와 같은 베이스 · requirements 로 인라인 빌드한다.
 * Testcontainers 의 classic builder 는 대상 단계 앞의 모든 단계를 실행해서 {@code web} 단계의
 * {@code COPY --from=frontend} 를 건너뛸 수 없기 때문이다.
 */
public final class AlembicPostgres {

    private static final Network NETWORK = Network.newNetwork();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("db");

    private static boolean ready;

    private AlembicPostgres() {}

    public static void register(DynamicPropertyRegistry registry) {
        start();
        registry.add("db.url", () -> POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + POSTGRES.getDatabaseName());
        registry.add("db.user", POSTGRES::getUsername);
        registry.add("db.password", POSTGRES::getPassword);
    }

    private static synchronized void start() {
        if (ready) {
            return;
        }
        POSTGRES.start();
        Path backend = Path.of("..", "backend").toAbsolutePath().normalize();
        ImageFromDockerfile image = new ImageFromDockerfile("glp1-be-alembic", false)
                .withFileFromPath("requirements.txt", backend.resolve("requirements.txt"))
                .withFileFromPath("alembic.ini", backend.resolve("alembic.ini"))
                .withFileFromPath("alembic", backend.resolve("alembic"))
                .withFileFromPath("app", backend.resolve("app"))
                .withDockerfileFromBuilder(b -> b.from("python:3.12-slim")
                        .workDir("/srv")
                        .copy("requirements.txt", "./")
                        .run("pip install --no-cache-dir -r requirements.txt")
                        .copy("alembic.ini", "./")
                        .copy("alembic", "./alembic")
                        .copy("app", "./app")
                        .build());
        try (GenericContainer<?> alembic = new GenericContainer<>(image)
                .withNetwork(NETWORK)
                .withEnv("DB_URL", "db:5432/" + POSTGRES.getDatabaseName())
                .withEnv("DB_USER", POSTGRES.getUsername())
                .withEnv("DB_PASSWORD", POSTGRES.getPassword())
                .withCommand("alembic", "upgrade", "head")
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(5)))) {
            alembic.start(); // 0 이 아닌 코드로 끝나면 여기서 예외 — 스키마 없이 테스트하지 않는다
        }
        ready = true;
    }
}
