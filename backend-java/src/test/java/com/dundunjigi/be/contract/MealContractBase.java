package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 식사 경로 계약 비교의 공통 도구 — 사용자 · 공공 DB 시드 · 끼니 만들기 · <b>DB 행 비교</b>.
 *
 * <p>쓰기는 쪽마다 다른 사용자다. 응답만 보지 않고 저장된 행(meals · medication_snapshots · satiety_logs · meal_items ·
 * user_corrections · task_queue)을 사용자별로 읽어 id · 시각 · image_key 의 uuid 를 지운 문자열로 비교한다 ({@link #sameRows}).
 *
 * <p>공공 DB 시드는 {@code MCT_} 로 시작하고 클래스가 끝나면 지운다 — 이름 매칭은 테이블 전체를 훑으므로 다른 클래스의
 * 결과를 흔들지 않게 한다 ({@code NutritionContractTest} 와 같은 방식).
 */
abstract class MealContractBase extends ContractTest {

    static final String MEALS = "/api/v1/meals";
    static final String GHOST = "00000000-0000-4000-8000-000000000000";
    static final String EATEN_AT = "2026-10-24T12:30:00+09:00";
    /** JPEG 매직 바이트로 시작하는 작은 파일. {@code {} 가 없다 — 본문 치환을 타지 않는다. */
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00};
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0x00, 0x00};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0x10, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    private static boolean seeded;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void seedFoods() {
        synchronized (MealContractBase.class) {
            if (seeded) {
                return;
            }
            // 이름 매칭 1위가 되도록 서로 겹치지 않는 이름. 기준량 100g
            food("MCT_EGGROLL", "계약계란말이", "GENERAL", "100.000");
            food("MCT_BANANA", "계약바나나", "GENERAL", "100.000");
            food("MCT_SOUP", "계약미역국", "GENERAL", "200.000");
            // 기준량 없음 — 후보는 있어도 환산하지 못한다
            food("MCT_NOSERV", "계약무게없는떡", "GENERAL", null);
            seeded = true;
        }
    }

    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        synchronized (MealContractBase.class) {
            jdbc.update("DELETE FROM meal_items WHERE food_ref_id LIKE ?", "MCT\\_%");
            jdbc.update("DELETE FROM food_refs WHERE id LIKE ?", "MCT\\_%");
            seeded = false;
        }
    }

    void food(String id, String name, String category, String serving) {
        jdbc.update("""
                insert into food_refs (id, name, category, serving_size, calories, protein_g, fat_g, carbohydrate_g,
                                       fiber_g, sodium_mg, dataset_version)
                values (?, ?, ?::food_category, ?::numeric, 150.000, 10.000, 8.000, 5.000, 0.500, 300.000, 'test')""",
                id, name, category, serving);
    }

    static Map<String, String> json(String user) {
        return Map.of("Content-Type", "application/json", "X-User-Id", "{" + user + "}");
    }

    static Map<String, String> as(String user) {
        return Map.of("X-User-Id", "{" + user + "}");
    }

    static Map<String, String> multipart(Multipart m, String user) {
        return Map.of("Content-Type", m.contentType(), "X-User-Id", "{" + user + "}");
    }

    /** 투약 기록 없는 사용자 (스냅숏 PRE_DOSE). */
    Vars user() {
        Vars v = new Vars();
        both("POST", "/api/v1/users/profile", Map.of("Content-Type", "application/json"),
                "{\"nickname\":\"m\",\"heightCm\":170,\"weightKg\":80,\"baselineIntake\":600}", v)
                .capture(v, "user", "/data/userId");
        return v;
    }

    /** 위고비 1.0 을 06-14 부터 맞는 사용자 — 스냅숏에 약제 · 용량 · 회차가 박힌다. */
    Vars medicated() {
        Vars v = user();
        both("POST", "/api/v1/medications", json("user"),
                "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"2026-06-14\"}", v);
        return v;
    }

    static String foodsBody(String items, String extra) {
        return foodsBody(EATEN_AT, items, extra);
    }

    /** 목록은 eaten_at · id 내림차순이라 같은 시각 끼니 여럿은 양쪽 순서가 갈린다 — 시각을 달리 준다. */
    static String foodsBody(String eatenAt, String items, String extra) {
        return "{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + eatenAt + "\",\"items\":" + items + extra + "}";
    }

    /** 고른 음식 두 개로 REVIEW_REQUIRED 끼니를 만들고 id 를 {@code {name}} 에, 항목 id 를 {@code {name}_i0..} 에 담는다. */
    Vars meal(Vars v, String name) {
        return meal(v, name, foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]", ""));
    }

    Vars meal(Vars v, String name, String body) {
        both("POST", MEALS, json("user"), body, v).capture(v, name, "/data/mealId");
        itemIds(v, name);
        return v;
    }

    /** 항목 id 를 표시 이름 · 양 순으로 {@code {meal}_i0..} 에 다시 담는다 (양쪽 순서가 같다). */
    void itemIds(Vars v, String meal) {
        for (Map<String, String> side : List.of(v.python, v.java)) {
            List<String> ids = jdbc.queryForList("select id::text from meal_items where meal_id = ?::uuid"
                    + " order by display_name, confirmed_amount, estimated_amount", String.class, side.get(meal));
            for (int i = 0; i < ids.size(); i++) {
                side.put(meal + "_i" + i, ids.get(i));
            }
        }
    }

    /** 양쪽 끼니에 같은 SQL 을 돌린다. {@code ?} 하나 = 끼니 id. */
    void sql(Vars v, String meal, String update) {
        for (Map<String, String> side : List.of(v.python, v.java)) {
            jdbc.update(update, java.util.UUID.fromString(side.get(meal)));
        }
    }

    // ── DB 행 비교 ─────────────────────────────────────────

    List<String> rows(String user) {
        List<String> out = new ArrayList<>();
        out.addAll(jdbc.query("""
                select m.meal_type::text, m.status::text, m.is_recalculation, m.skipped, m.raw_text,
                       regexp_replace(coalesce(m.image_key, ''), '[0-9a-f-]{36}', '<uuid>'), m.total_kcal::text,
                       m.total_protein_g::text, m.total_fat_g::text, m.total_carb_g::text, m.total_fiber_g::text,
                       m.total_sodium_mg::text, to_char(m.eaten_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI:SS.US'),
                       (m.deleted_at is not null), s.stage::text, s.drug_name, s.dose_mg::text, s.injection_count,
                       (s.source_record_id is not null), sl.satiety_before,
                       (select count(*) from qqs_evaluations q where q.meal_id = m.id)
                from meals m join medication_snapshots s on s.id = m.medication_snapshot_id
                left join satiety_logs sl on sl.meal_id = m.id
                where m.user_id = ?::uuid order by m.eaten_at, m.created_at""",
                (rs, n) -> "meal " + row(rs, 21), user));
        out.addAll(jdbc.query("""
                select i.food_ref_id, i.original_food_name, i.display_name, i.estimated_amount::text, i.estimated_unit,
                       i.estimated_amount_g::text, i.confirmed_amount::text, i.confirmed_unit, i.confirmed_amount_g::text,
                       i.confidence::text, i.source::text, i.manual_kcal::text, i.manual_protein_g::text,
                       i.manual_fat_g::text, i.manual_carb_g::text, i.manual_fiber_g::text, i.manual_sodium_mg::text,
                       (i.raw_ai_result is not null)
                from meal_items i join meals m on m.id = i.meal_id
                where m.user_id = ?::uuid
                order by m.eaten_at, m.created_at, i.display_name, i.confirmed_amount, i.confirmed_unit""",
                (rs, n) -> "item " + row(rs, 18), user));
        out.addAll(jdbc.query("""
                select i.display_name, c.original_value::text, c.corrected_value::text
                from user_corrections c join meal_items i on i.id = c.meal_item_id join meals m on m.id = i.meal_id
                where m.user_id = ?::uuid order by m.eaten_at, i.display_name, c.corrected_at, c.original_value::text""",
                (rs, n) -> "correction " + row(rs, 3), user));
        out.addAll(jdbc.query("""
                select t.type, t.status::text, (t.payload - 'mealId' - 'imageKey')::text,
                       regexp_replace(coalesce(t.payload ->> 'imageKey', ''), '[0-9a-f-]{36}', '<uuid>'), t.attempts
                from task_queue t join meals m on m.id::text = t.payload ->> 'mealId'
                where m.user_id = ?::uuid order by m.eaten_at, t.type""",
                (rs, n) -> "task " + row(rs, 5), user));
        return out;
    }

    private static String row(java.sql.ResultSet rs, int columns) throws java.sql.SQLException {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= columns; i++) {
            if (i > 1) {
                sb.append('|');
            }
            sb.append(rs.getString(i));
        }
        return sb.toString();
    }

    /** 저장된 행이 양쪽 같다 (id · 생성 시각 제외). */
    void sameRows(Vars v) {
        assertThat(rows(v.java.get("user"))).isEqualTo(rows(v.python.get("user")));
    }

    /** GET — skip 은 비교에서 뺄 JSON Pointer. */
    Exchange get(Vars v, String path, String... skip) {
        return both("GET", path, as("user"), (byte[]) null, v, Set.of(skip));
    }

    /** 바이트 본문(multipart)을 양쪽에. */
    Exchange send(Vars v, Multipart m) {
        return both("POST", MEALS, multipart(m, "user"), m.body(), v, Set.of());
    }
}
