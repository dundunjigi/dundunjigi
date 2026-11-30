package com.dundunjigi.be.support;

import java.time.Duration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 운영과 같은 스키마의 Postgres. 스키마는 Java 가 만들지 않고 Python backend 의 Alembic 이 만든다.
 * JVM 하나당 한 번 띄우고 Testcontainers 가 종료 시 정리한다.
 *
 * <p>Alembic 은 {@link PythonBackendImage} 에서 돈다.
 */
public final class AlembicPostgres {

    private static final Network NETWORK = Network.newNetwork();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("db");

    private static boolean ready;

    private AlembicPostgres() {}

    public static void register(DynamicPropertyRegistry registry) {
        ensureStarted();
        registry.add("db.url", () -> POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + POSTGRES.getDatabaseName());
        registry.add("db.user", POSTGRES::getUsername);
        registry.add("db.password", POSTGRES::getPassword);
    }

    /** Postgres 를 띄우고 Alembic 으로 스키마까지 만든다. 이미 했으면 아무것도 하지 않는다. */
    public static synchronized void ensureStarted() {
        if (ready) {
            return;
        }
        POSTGRES.start();
        try (GenericContainer<?> alembic = new GenericContainer<>(PythonBackendImage.get())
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

    /** 같은 DB 에 붙을 컨테이너(Python API 등)가 쓰는 네트워크. 그 안에서 DB 는 {@code db:5432} 다. */
    public static Network network() {
        return NETWORK;
    }

    public static String databaseName() {
        return POSTGRES.getDatabaseName();
    }

    public static String username() {
        return POSTGRES.getUsername();
    }

    public static String password() {
        return POSTGRES.getPassword();
    }
}
