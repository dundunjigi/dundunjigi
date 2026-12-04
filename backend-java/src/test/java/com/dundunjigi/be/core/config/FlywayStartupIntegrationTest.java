package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.AlembicPostgres;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * api 기동이 {@link FlywayConfig} 의 판정을 거친다. Alembic DB 위에서 컨텍스트가 뜨려면 baseline 이 JPA validate 보다
 * 먼저 끝나야 한다 — Spring 기본 migrate 는 이 DB 에서 실패한다.
 */
@SpringBootTest
class FlywayStartupIntegrationTest {

    private static final String DATABASE = "fw_startup";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AlembicPostgres.createDatabase(DATABASE);
        AlembicPostgres.runAlembic(DATABASE);
        String url = AlembicPostgres.jdbcUrl(DATABASE).substring("jdbc:postgresql://".length());
        registry.add("db.url", () -> url);
        registry.add("db.user", AlembicPostgres::username);
        registry.add("db.password", AlembicPostgres::password);
    }

    @Test
    void startingOnAnAlembicDatabaseBaselinesIt() throws SQLException {
        try (Connection c = DriverManager.getConnection(
                        AlembicPostgres.jdbcUrl(DATABASE), AlembicPostgres.username(), AlembicPostgres.password());
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery(
                        "select string_agg(version || ' ' || type, ',') from flyway_schema_history")) {
            r.next();
            assertThat(r.getString(1)).isEqualTo("1 BASELINE");
        }
    }
}
