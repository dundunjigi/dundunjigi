package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.support.AlembicPostgres;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/** 기동 때 DB 상태별 동작 (스펙 3절). */
class FlywayConfigTest {

    private static final String TABLES =
            "select tablename from pg_tables where schemaname = 'public' order by 1";
    private static final String HISTORY =
            "select version, type from flyway_schema_history order by installed_rank";

    @Test
    void anEmptyDatabaseGetsTheSchema() throws SQLException {
        AlembicPostgres.createDatabase("fw_empty");

        migrate("fw_empty");

        assertThat(query("fw_empty", HISTORY)).containsExactly("1|SQL");
        assertThat(query("fw_empty", TABLES)).contains("users", "task_queue");
    }

    @Test
    void migratingAgainDoesNothing() throws SQLException {
        AlembicPostgres.createDatabase("fw_again");
        migrate("fw_again");

        migrate("fw_again");

        assertThat(query("fw_again", HISTORY)).containsExactly("1|SQL");
    }

    @Test
    void anAlembicDatabaseAtHeadIsTakenOverWithItsRows() throws SQLException {
        AlembicPostgres.createDatabase("fw_alembic");
        AlembicPostgres.runAlembic("fw_alembic");
        execute("fw_alembic",
                "insert into food_refs (id, name, dataset_version) values ('KEEP', '남는 행', 'test')");

        migrate("fw_alembic");
        migrate("fw_alembic");

        assertThat(query("fw_alembic", HISTORY)).containsExactly("1|BASELINE");
        assertThat(query("fw_alembic", "select name from food_refs where id = 'KEEP'")).containsExactly("남는 행");
        assertThat(query("fw_alembic", "select version_num from alembic_version"))
                .containsExactly(FlywayConfig.ALEMBIC_HEAD);
    }

    @Test
    void anOlderAlembicDatabaseIsRefused() throws SQLException {
        refused("fw_old", "create table alembic_version (version_num varchar(32))",
                "insert into alembic_version values ('9f2d6b4e1a7c')");
    }

    @Test
    void anEmptyAlembicVersionTableIsRefused() throws SQLException {
        refused("fw_noversion", "create table alembic_version (version_num varchar(32))");
    }

    @Test
    void severalAlembicHeadsAreRefused() throws SQLException {
        refused("fw_heads", "create table alembic_version (version_num varchar(32))",
                "insert into alembic_version values ('" + FlywayConfig.ALEMBIC_HEAD + "'), ('9f2d6b4e1a7c')");
    }

    @Test
    void anUnknownTableIsRefused() throws SQLException {
        refused("fw_unknown", "create table somebody_else (id int)");
    }

    @Test
    void anUnknownTypeIsRefused() throws SQLException {
        refused("fw_type", "create type somebody_else as enum ('A')");
    }

    @Test
    void theWorkerProfileDoesNotMigrate() throws IOException {
        var sources = new YamlPropertySourceLoader()
                .load("worker", new ClassPathResource("application-worker.yml"));

        assertThat(sources.get(0).getProperty("spring.flyway.enabled")).isEqualTo(false);
    }

    private static void refused(String database, String... setup) throws SQLException {
        AlembicPostgres.createDatabase(database);
        execute(database, setup);
        List<String> before = query(database, TABLES);

        assertThatThrownBy(() -> migrate(database))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(FlywayConfig.ALEMBIC_HEAD);
        assertThat(query(database, TABLES)).isEqualTo(before);
    }

    private static void migrate(String database) {
        FlywayConfig.migrate(Flyway.configure()
                .dataSource(AlembicPostgres.jdbcUrl(database), AlembicPostgres.username(), AlembicPostgres.password())
                .load());
    }

    private static Connection open(String database) throws SQLException {
        return DriverManager.getConnection(
                AlembicPostgres.jdbcUrl(database), AlembicPostgres.username(), AlembicPostgres.password());
    }

    private static void execute(String database, String... statements) throws SQLException {
        try (Connection c = open(database); Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }

    private static List<String> query(String database, String sql) throws SQLException {
        try (Connection c = open(database); Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            List<String> rows = new ArrayList<>();
            while (r.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                    row.add(r.getString(i));
                }
                rows.add(String.join("|", row));
            }
            return rows;
        }
    }
}
