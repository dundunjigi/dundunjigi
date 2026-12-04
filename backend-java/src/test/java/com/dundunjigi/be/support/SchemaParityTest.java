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

/**
 * Flyway 와 Alembic 이 만드는 스키마가 같다. Python 이미지({@link PythonBackendImage})를 만드는 테스트는 이것뿐이다.
 * {@code backend/} 를 지울 때(M6b-3) 함께 지운다.
 */
class SchemaParityTest {

    private static final String ALEMBIC = "schema_alembic";
    private static final String FLYWAY = "schema_flyway";
    private static final String OWN_TABLES = "('alembic_version', 'flyway_schema_history')";
    /** pg_class c 가 두 도구의 기록 테이블도, 그 인덱스도 아니다. */
    private static final String NOT_OWN_RELATION = "c.relname not in " + OWN_TABLES
            + " and not exists (select 1 from pg_index i join pg_class o on o.oid = i.indrelid"
            + " where i.indexrelid = c.oid and o.relname in " + OWN_TABLES + ")";

    @BeforeAll
    static void build() {
        TestPostgres.createDatabase(ALEMBIC);
        TestPostgres.createDatabase(FLYWAY);
        TestPostgres.runAlembic(ALEMBIC);
        TestPostgres.migrateWithFlyway(FLYWAY);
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
                "select extname from pg_extension order by 1",
                // 테이블 · 컬럼 (그 밖의 relation 포함) 주석. attnum 은 지운 컬럼이 있으면 달라지므로 이름으로 비교한다
                "select c.relname, a.attname, d.description from pg_description d"
                        + " join pg_class c on c.oid = d.objoid and d.classoid = 'pg_class'::regclass"
                        + " join pg_namespace n on n.oid = c.relnamespace"
                        + " left join pg_attribute a on a.attrelid = c.oid and a.attnum = d.objsubid"
                        + " where n.nspname = 'public' and " + NOT_OWN_RELATION + " order by 1, 2",
                // 도메인 · 복합 · 범위 타입 (테이블의 행 타입은 뺀다)
                "select t.typtype, t.typname, format_type(t.typbasetype, t.typtypmod), t.typnotnull, t.typdefault"
                        + " from pg_type t join pg_namespace n on n.oid = t.typnamespace"
                        + " left join pg_class c on c.oid = t.typrelid"
                        + " where n.nspname = 'public' and t.typtype in ('d', 'c', 'r', 'm')"
                        + " and (c.oid is null or c.relkind <> 'r') order by 1, 2",
                // 테이블 · 인덱스의 저장 설정 (UNLOGGED · fillfactor 등)
                "select c.relname, c.relpersistence, c.reloptions from pg_class c"
                        + " join pg_namespace n on n.oid = c.relnamespace"
                        + " where n.nspname = 'public' and c.relkind in ('r', 'i') and " + NOT_OWN_RELATION
                        + " order by 1");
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

    @Test
    void theAlembicHeadIsTheOneTheTestsAssume() throws SQLException {
        assertThat(rows(ALEMBIC, "select version_num from alembic_version"))
                .containsExactly(TestPostgres.ALEMBIC_HEAD);
    }

    private static List<String> rows(String database, String query) throws SQLException {
        try (Connection c = DriverManager.getConnection(
                        TestPostgres.jdbcUrl(database), TestPostgres.username(), TestPostgres.password());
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
