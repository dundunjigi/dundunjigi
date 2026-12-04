package com.dundunjigi.be.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 운영과 같은 스키마의 Postgres. 스키마는 Flyway 가 만든다. Alembic({@link #runAlembic})은 {@link SchemaParityTest} 에서만 돈다.
 * JVM 하나당 한 번 띄우고 JVM 종료 훅으로 내린다.
 *
 * <p>Windows 에서는 TESTCONTAINERS_RYUK_DISABLED=true 로 돌려 Ryuk 이 정리하지 않는다. 훅이 없으면
 * 실행마다 Postgres 컨테이너와 네트워크가 남는다. Ryuk 이 있어도 stop 은 두 번 해도 된다.
 */
public final class TestPostgres {

    /**
     * {@link #createAlembicHeadDatabase} 가 적는 Alembic 버전. 실제 Alembic head 와 같은지는 {@link SchemaParityTest} 가,
     * {@code FlywayConfig} 의 것과 같은지는 {@code FlywayConfigTest} 가 본다.
     */
    public static final String ALEMBIC_HEAD = "3a9c7e5b2d41";

    /** {@link #runAlembic} 의 컨테이너가 DB 에 붙는 네트워크. 그 안에서 DB 는 {@code db:5432} 다. */
    private static final Network NETWORK = Network.newNetwork();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("db");

    private static boolean started;
    private static boolean ready;

    private TestPostgres() {}

    public static void register(DynamicPropertyRegistry registry) {
        ensureStarted();
        registry.add("db.url", () -> POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + POSTGRES.getDatabaseName());
        registry.add("db.user", POSTGRES::getUsername);
        registry.add("db.password", POSTGRES::getPassword);
    }

    private static synchronized void startPostgres() {
        if (started) {
            return;
        }
        POSTGRES.start();
        Runtime.getRuntime().addShutdownHook(new Thread(TestPostgres::stopAll, "test-postgres-stop"));
        started = true;
    }

    /** Postgres 를 띄우고 Flyway 로 스키마까지 만든다. 이미 했으면 아무것도 하지 않는다. */
    public static synchronized void ensureStarted() {
        if (ready) {
            return;
        }
        startPostgres();
        migrateWithFlyway(POSTGRES.getDatabaseName());
        ready = true;
    }

    /**
     * 같은 Postgres 에 빈 DB 를 새로 만든다 (있으면 지우고 만든다).
     * 이름은 따옴표 없이 SQL 에 들어가므로 소문자 · 숫자 · 밑줄로 된 식별자(첫 글자는 숫자가 아니게)여야 한다.
     */
    public static synchronized void createDatabase(String name) {
        startPostgres();
        try (Connection c = DriverManager.getConnection(
                        jdbcUrl(POSTGRES.getDatabaseName()), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
            s.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException("테스트 DB 생성 실패: " + name, e);
        }
    }

    public static synchronized String jdbcUrl(String database) {
        startPostgres();
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    public static synchronized void migrateWithFlyway(String database) {
        Flyway.configure()
                .dataSource(jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema("public") // application.yml 과 같다
                .load()
                .migrate();
    }

    /**
     * Alembic 이 head 까지 만든 것과 같은 상태의 DB. Flyway 로 만들고 기록 테이블을 {@code alembic_version} 으로 바꾼다 —
     * 두 도구의 스키마가 같음은 {@link SchemaParityTest} 가 지킨다.
     */
    public static synchronized void createAlembicHeadDatabase(String name) {
        createDatabase(name);
        migrateWithFlyway(name);
        try (Connection c = DriverManager.getConnection(jdbcUrl(name), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement s = c.createStatement()) {
            s.execute("drop table public.flyway_schema_history");
            s.execute("create table public.alembic_version (version_num varchar(32) not null primary key)");
            s.execute("insert into public.alembic_version values ('" + ALEMBIC_HEAD + "')");
        } catch (SQLException e) {
            throw new IllegalStateException("Alembic 상태의 테스트 DB 생성 실패: " + name, e);
        }
    }

    /** Python backend 의 {@code alembic upgrade head}. {@link SchemaParityTest} 만 쓴다 ({@link PythonBackendImage}). */
    public static synchronized void runAlembic(String database) {
        startPostgres();
        try (GenericContainer<?> alembic = new GenericContainer<>(PythonBackendImage.get())
                .withNetwork(NETWORK)
                .withEnv("DB_URL", "db:5432/" + database)
                .withEnv("DB_USER", POSTGRES.getUsername())
                .withEnv("DB_PASSWORD", POSTGRES.getPassword())
                .withCommand("alembic", "upgrade", "head")
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(5)))) {
            alembic.start(); // 0 이 아닌 코드로 끝나면 여기서 예외
        }
    }

    // 종료 중이라 하나가 실패해도 나머지는 계속 내린다
    private static synchronized void stopAll() {
        quietly(POSTGRES::stop);
        quietly(NETWORK::close);
    }

    private static void quietly(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            System.err.println("테스트 컨테이너 정리 실패: " + e);
        }
    }

    public static String username() {
        return POSTGRES.getUsername();
    }

    public static String password() {
        return POSTGRES.getPassword();
    }
}
