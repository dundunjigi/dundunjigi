package com.dundunjigi.be.core.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 기동 때 DB 상태를 보고 마이그레이션한다. Alembic(Python)이 만든 DB 는 {@link #ALEMBIC_HEAD} 일 때만 데이터를 둔 채
 * V1 로 표시해 넘겨받는다. {@code baseline-on-migrate} 는 비어 있지 않은 DB 를 가리지 않으므로 켜지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class FlywayConfig {

    /** V1 이 옮겨 온 Alembic revision. */
    static final String ALEMBIC_HEAD = "3a9c7e5b2d41";

    /** {@link #ALEMBIC_HEAD} 의 스키마에 해당하는 Flyway 버전. */
    private static final String BASELINE_VERSION = "1";

    private static final Logger log = LoggerFactory.getLogger(FlywayConfig.class);

    private enum State { EMPTY, MANAGED, ALEMBIC_HEAD_DATABASE, REFUSED }

    @Bean
    FlywayMigrationStrategy flywayMigrationStrategy() {
        return FlywayConfig::migrate;
    }

    static void migrate(Flyway flyway) {
        State state = inspect(flyway);
        if (state == State.REFUSED) {
            throw new IllegalStateException("이 DB 는 넘겨받을 수 없다. Flyway 기록도 없고 Alembic " + ALEMBIC_HEAD
                    + " 도 아닌데 비어 있지 않다. Alembic DB 라면 먼저 " + ALEMBIC_HEAD + " 까지 올린다");
        }
        if (state == State.ALEMBIC_HEAD_DATABASE) {
            String configured = flyway.getConfiguration().getBaselineVersion().getVersion();
            if (!BASELINE_VERSION.equals(configured)) {
                throw new IllegalStateException("Alembic " + ALEMBIC_HEAD + " DB 는 버전 " + BASELINE_VERSION
                        + " 로만 넘겨받는다. 설정된 baseline-version: " + configured);
            }
            log.info("Alembic {} DB 를 Flyway 버전 {} 로 넘겨받는다", ALEMBIC_HEAD, BASELINE_VERSION);
            flyway.baseline();
        }
        flyway.migrate();
    }

    private static State inspect(Flyway flyway) {
        try (Connection c = flyway.getConfiguration().getDataSource().getConnection();
                Statement s = c.createStatement()) {
            if (exists(s, "select to_regclass('public.flyway_schema_history') is not null")) {
                return State.MANAGED;
            }
            if (exists(s, "select to_regclass('public.alembic_version') is not null")) {
                List<String> versions = new ArrayList<>();
                try (ResultSet r = s.executeQuery("select version_num from public.alembic_version")) {
                    while (r.next()) {
                        versions.add(r.getString(1));
                    }
                }
                return versions.equals(List.of(ALEMBIC_HEAD)) ? State.ALEMBIC_HEAD_DATABASE : State.REFUSED;
            }
            boolean occupied = exists(s, "select exists (select 1 from pg_class c join pg_namespace n"
                    + " on n.oid = c.relnamespace where n.nspname = 'public')"
                    + " or exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace"
                    + " where n.nspname = 'public')"
                    + " or exists (select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace"
                    + " where n.nspname = 'public')");
            return occupied ? State.REFUSED : State.EMPTY;
        } catch (SQLException e) {
            throw new IllegalStateException("DB 상태를 확인하지 못했다", e);
        }
    }

    private static boolean exists(Statement s, String query) throws SQLException {
        try (ResultSet r = s.executeQuery(query)) {
            return r.next() && r.getBoolean(1);
        }
    }
}
