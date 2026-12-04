package com.dundunjigi.be.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Flyway 와 Alembic 이 만드는 스키마가 같다. {@code backend/} 를 지울 때(M6b-3) 함께 지운다. */
class SchemaParityTest {

    private static final String ALEMBIC = "schema_alembic";
    private static final String FLYWAY = "schema_flyway";
    private static final String OWN_TABLES = "('alembic_version', 'flyway_schema_history')";

    @BeforeAll
    static void build() {
        AlembicPostgres.createDatabase(ALEMBIC);
        AlembicPostgres.createDatabase(FLYWAY);
        AlembicPostgres.runAlembic(ALEMBIC);
        AlembicPostgres.migrateWithFlyway(FLYWAY);
    }

    static List<String> catalogQueries() {
        return List.of(
                // 테이블
                "select tablename from pg_tables where schemaname = 'public' and tablename not in " + OWN_TABLES
                        + " order by 1",
                // 컬럼: 순서 · 타입 · NULL · 기본값
                "select c.relname, row_number() over (partition by c.relname order by a.attnum), a.attname,"
                        + " format_type(a.atttypid, a.atttypmod), a.attnotnull, pg_get_expr(d.adbin, d.adrelid),"
                        + " a.attidentity, a.attgenerated, a.attcollation"
                        + " from pg_attribute a join pg_class c on c.oid = a.attrelid"
                        + " join pg_namespace n on n.oid = c.relnamespace"
                        + " left join pg_attrdef d on d.adrelid = a.attrelid and d.adnum = a.attnum"
                        + " where n.nspname = 'public' and c.relkind = 'r' and a.attnum > 0 and not a.attisdropped"
                        + " and c.relname not in " + OWN_TABLES + " order by 1, 2",
                // 제약
                "select c.relname, k.conname, pg_get_constraintdef(k.oid), k.condeferrable, k.convalidated"
                        + " from pg_constraint k join pg_class c on c.oid = k.conrelid"
                        + " join pg_namespace n on n.oid = c.relnamespace"
                        + " where n.nspname = 'public' and c.relname not in " + OWN_TABLES + " order by 1, 2",
                // 인덱스
                "select tablename, indexname, indexdef from pg_indexes where schemaname = 'public' and tablename not in "
                        + OWN_TABLES + " order by 1, 2",
                // ENUM 라벨과 순서
                "select t.typname, row_number() over (partition by t.typname order by e.enumsortorder), e.enumlabel"
                        + " from pg_enum e join pg_type t on t.oid = e.enumtypid"
                        + " join pg_namespace n on n.oid = t.typnamespace where n.nspname = 'public' order by 1, 2",
                // 그 밖의 객체 (뷰 · 시퀀스 · 함수 · 트리거 · 확장)
                "select relkind, relname from pg_class c join pg_namespace n on n.oid = c.relnamespace"
                        + " where n.nspname = 'public' and relkind in ('v', 'm', 'S', 'f', 'p') order by 1, 2",
                "select proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace"
                        + " where n.nspname = 'public' order by 1",
                "select tgname from pg_trigger where not tgisinternal order by 1",
                "select extname from pg_extension order by 1");
    }

    @ParameterizedTest
    @MethodSource("catalogQueries")
    void sameCatalog(String query) throws SQLException {
        assertThat(rows(FLYWAY, query)).isEqualTo(rows(ALEMBIC, query));
    }

    @Test
    void theComparisonSeesTheWholeSchema() throws SQLException {
        assertThat(rows(FLYWAY, catalogQueries().get(0))).hasSize(22);
    }

    private static List<String> rows(String database, String query) throws SQLException {
        try (Connection c = DriverManager.getConnection(
                        AlembicPostgres.jdbcUrl(database), AlembicPostgres.username(), AlembicPostgres.password());
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery(query)) {
            List<String> rows = new ArrayList<>();
            int columns = r.getMetaData().getColumnCount();
            while (r.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    row.add(String.valueOf(r.getString(i)));
                }
                rows.add(String.join(" | ", row));
            }
            return rows;
        }
    }
}
