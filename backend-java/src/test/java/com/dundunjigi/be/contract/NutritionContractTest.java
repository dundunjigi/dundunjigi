package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * GET /api/v1/nutrition/candidates — Python {@code test_nutrition_candidates_api.py} 사례와 경계값의 응답을
 * 녹화한 Python 의 답과 비교한다.
 *
 * <p>검색은 테이블 전체를 훑으므로 픽스처는 클래스마다 한 번만 넣고(모든 시나리오가 같은 행 집합을 본다), id 는
 * {@code NCT_} 로 시작한다. 배열은 {@link JsonShape} 가 원소 순서대로 비교하므로 후보 순서도 함께 비교된다 —
 * 아래 명시 단언은 픽스처가 그 순서 규칙을 실제로 건드리는지 확인하는 용도다.
 */
class NutritionContractTest extends ContractTest {

    static final String PATH = "/api/v1/nutrition/candidates";
    static final Map<String, String> AS_USER = Map.of("X-User-Id", "00000000-0000-4000-8000-0000000000a1");

    private static boolean seeded;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        synchronized (NutritionContractTest.class) {
            if (seeded) {
                return;
            }
            // 명세 예시 (test_candidates_returns_the_shape_from_the_spec)
            row("NCT_EGG", "달걀_삶은것", "GENERAL", "100.000", "155.000", "13.000", "11.000", "1.000", "0.000", "124.000");
            // 기준량 200g — 환산하지 않는다
            row("NCT_MIYEOK", "미역국", "GENERAL", "200.000", "80.000", "3.000", "1.500", "4.000", "0.500", "600.000");
            for (int i = 0; i < 7; i++) {
                food("NCT_EGG_" + i, "계란요리" + i, "GENERAL");
            }
            food("NCT_RICE_0", "김밥", "GENERAL");
            food("NCT_RICE_1", "국밥", "GENERAL");
            food("NCT_RICE_2", "볶음밥", "GENERAL");
            // NaN — Postgres NUMERIC 만 담을 수 있다 (Infinity 는 정밀도가 있는 컬럼에 못 넣는다)
            row("NCT_NAN", "깨진데이터", "GENERAL", "NaN", "NaN", "1.000", null, null, null, null);
            // 같은 이름 — NULL · GENERAL · PROCESSED. (category = 'GENERAL') DESC 에서 NULL 이 맨 앞이다
            food("NCT_DJ_P", "된장찌개", "PROCESSED");
            food("NCT_DJ_G", "된장찌개", "GENERAL");
            food("NCT_DJ_N", "된장찌개", null);
            // 같은 이름 · 같은 category — id 로 순서가 고정된다
            food("NCT_JC_2", "잡채", "GENERAL");
            food("NCT_JC_1", "잡채", "GENERAL");
            // 와일드카드 · 이스케이프 문자는 글자로 취급
            food("NCT_PCT", "할인%과자", "PROCESSED");
            food("NCT_PCT_X", "할인율과자", "PROCESSED");
            food("NCT_BS", "역슬\\래시빵", "PROCESSED");
            food("NCT_BS_X", "역슬래시빵", "PROCESSED");
            food("NCT_US", "밑_줄떡", "GENERAL");
            // 오타 구제 · 퍼지 순서
            food("NCT_KC_1", "김치찌개", "GENERAL");
            food("NCT_KC_2", "돼지김치찌개", "GENERAL");
            food("NCT_KC_3", "김치찌개라면", "PROCESSED");
            food("NCT_KC_4", "김치볶음밥", "GENERAL");
            food("NCT_KC_5", "참치찌개", "GENERAL");
            food("NCT_KC_6", "치즈김치", null);
            // 긴 검색어의 앞 조각 8개만 쓰는지
            food("NCT_LONG_1", "가나다라", "GENERAL");
            food("NCT_LONG_2", "자차카타", "GENERAL");
            // 앞 8조각 중 4개(가나·나다·다라·라마)가 겹친다 — 상한이 있으면 4 >= 4 로 후보, 없으면(11조각) 4 < 6 로 탈락
            food("NCT_LONG_3", "가나다라마", "GENERAL");
            // limit 상한(20)을 넘기는 일치
            for (int i = 0; i < 25; i++) {
                food(String.format("NCT_TOFU_%02d", i), String.format("두부요리%02d", 24 - i), i % 3 == 0 ? "PROCESSED" : "GENERAL");
            }
            // 이모지 · 비 BMP 글자
            food("NCT_EMOJI", "😀😀스낵", "PROCESSED");
            seeded = true;
        }
    }

    /**
     * 심은 행을 지운다 — DB 는 테스트 클래스끼리 같이 쓴다. 남기면 다른 클래스의 이름 매칭(퍼지)이 {@code NCT_*} 를 집는다.
     */
    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        synchronized (NutritionContractTest.class) {
            jdbc.update("DELETE FROM meal_items WHERE food_ref_id LIKE ?", "NCT\\_%");
            jdbc.update("DELETE FROM food_refs WHERE id LIKE ?", "NCT\\_%");
            seeded = false;
        }
    }

    private void food(String id, String name, String category) {
        row(id, name, category, "100.000", "50.000", "3.000", "1.500", "4.000", "0.500", "600.000");
    }

    private void row(String id, String name, String category, String serving, String kcal, String protein, String fat,
            String carb, String fiber, String sodium) {
        jdbc.update("""
                insert into food_refs (id, name, category, serving_size, calories, protein_g, fat_g, carbohydrate_g,
                                       fiber_g, sodium_mg, dataset_version)
                values (?, ?, ?::food_category, ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?::numeric,
                        ?::numeric, ?::numeric, 'test')""",
                id, name, category, serving, kcal, protein, fat, carb, fiber, sodium);
    }

    /** {@code key=value} 쌍으로 쿼리 문자열을 만든다. 값은 UTF-8 퍼센트 인코딩. */
    static String query(String... kv) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < kv.length; i += 2) {
            parts.add(kv[i] + "=" + URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
        }
        return PATH + "?" + String.join("&", parts);
    }

    Exchange get(String path) {
        return both("GET", path, AS_USER, null);
    }

    static List<String> ids(Exchange e) {
        List<String> out = new ArrayList<>();
        for (JsonNode c : e.python().body().at("/data/candidates")) {
            out.add(c.get("foodRefId").asString());
        }
        return out;
    }

    static List<String> names(Exchange e) {
        List<String> out = new ArrayList<>();
        for (JsonNode c : e.python().body().at("/data/candidates")) {
            out.add(c.get("name").asString());
        }
        return out;
    }

    // ---- Python test_nutrition_candidates_api.py ----

    @Test
    void shape_from_the_spec() {
        Exchange e = get(query("q", "달걀", "limit", "5"));
        assertThat(e.python().status()).isEqualTo(200);
        assertThat(ids(e)).containsExactly("NCT_EGG");
    }

    @Test
    void nutrition_is_per_serving_size_not_scaled() {
        Exchange e = get(query("q", "미역국"));
        assertThat(e.python().body().at("/data/candidates/0/servingSizeG").asDouble()).isEqualTo(200.0);
    }

    @Test
    void empty_list_when_nothing_matches() {
        Exchange e = get(query("q", "존재하지않는음식"));
        assertThat(e.python().body().at("/data/candidates").size()).isZero();
    }

    @Test
    void limit_caps_and_defaults_to_5() {
        assertThat(ids(get(query("q", "계란", "limit", "2")))).hasSize(2);
        assertThat(ids(get(query("q", "계란")))).hasSize(5);
    }

    @Test
    void requires_a_user_header() {
        both("GET", query("q", "미역국"), Map.of(), null);
    }

    @Test
    void rejects_a_missing_query() {
        get(PATH);
        get(PATH + "?limit=5");
    }

    @Test
    void accepts_a_single_character_query() {
        Exchange e = get(query("q", "밥"));
        assertThat(names(e)).startsWith("국밥", "김밥");
    }

    @Test
    void rejects_a_limit_beyond_the_cap() {
        get(query("q", "미역국", "limit", "21"));
    }

    @Test
    void rejects_a_query_that_normalizes_to_nothing() {
        Exchange e = get(query("q", "_ _"));
        assertThat(e.python().status()).isEqualTo(422);
    }

    @Test
    void never_emits_nan() {
        Exchange e = get(query("q", "깨진데이터"));
        assertThat(e.java().raw()).doesNotContain("NaN");
        assertThat(e.python().body().at("/data/candidates/0/servingSizeG").isNull()).isTrue();
    }

    @Test
    void every_token_matches_before_fuzzy_fill() {
        Exchange e = get(query("q", "밥 국"));
        assertThat(names(e)).first().isEqualTo("국밥");
    }

    @Test
    void rejects_absurdly_many_words() {
        get(query("q", "가나 다라 마바 사아 자차 카타 파하 거너 더러 머버 서어 저처 커터"));
        get(query("q", "가나 다라 마바 사아 자차 카타 파하 거너 더러 머버 서어 저처"));
    }

    // ---- 정렬 ----

    @Test
    void null_category_then_general_then_processed() {
        Exchange e = get(query("q", "된장찌개"));
        assertThat(ids(e)).containsExactly("NCT_DJ_N", "NCT_DJ_G", "NCT_DJ_P");
    }

    @Test
    void same_name_same_category_ordered_by_id() {
        Exchange e = get(query("q", "잡채"));
        assertThat(ids(e)).containsExactly("NCT_JC_1", "NCT_JC_2");
    }

    @Test
    void limit_20_over_many_matches() {
        Exchange e = get(query("q", "두부", "limit", "20"));
        assertThat(ids(e)).hasSize(20);
        get(query("q", "두부요리", "limit", "1"));
    }

    // ---- 퍼지 ----

    @Test
    void typo_rescue() {
        Exchange e = get(query("q", "김치찌게"));
        assertThat(names(e)).contains("김치찌개");
        get(query("q", "김치찌게", "limit", "1"));
        get(query("q", "김치찌게", "limit", "2"));
    }

    @Test
    void fuzzy_fills_after_exact_and_excludes_them() {
        Exchange e = get(query("q", "김치 찌개", "limit", "20"));
        assertThat(ids(e)).doesNotHaveDuplicates().contains("NCT_DJ_N", "NCT_KC_1");
        get(query("q", "김치 찌개", "limit", "3"));
    }

    @Test
    void long_query_uses_first_8_fragments() {
        Exchange e = get(query("q", "가나다라마바사아자차카타", "limit", "20"));
        assertThat(ids(e)).containsExactly("NCT_LONG_3");
        get(query("q", "가나다라마바사아자차카", "limit", "20"));
        get(query("q", "카차자아사바마라다나가", "limit", "20"));
    }

    @Test
    void repeated_fragments_are_deduplicated() {
        // 중복을 지우면 조각 [김치, 찌개] → 최소 1점이라 된장찌개(찌개만 겹침)가 후보다.
        // 지우지 않으면 [김치, 김치, 김치, 찌개] → 최소 2점이라 탈락하고, 김치만 든 이름이 3점으로 앞선다
        Exchange e = get(query("q", "김치 김치 김치 찌개", "limit", "20"));
        assertThat(ids(e)).contains("NCT_DJ_N", "NCT_DJ_G", "NCT_DJ_P");
        get(query("q", "김치김치", "limit", "20"));
        get(query("q", "김치 김치 치즈", "limit", "20"));
    }

    @Test
    void single_char_tokens_only() {
        get(query("q", "밥 국 떡", "limit", "20"));
        get(query("q", "떡", "limit", "20"));
    }

    // ---- q 경계 ----

    @ParameterizedTest
    @ValueSource(strings = {
        "", " ", "_", "__", "  _  ", "%", "%%", "\\", "\\\\", "_%", "할인%과자", "할인%", "역슬\\래시", "밑 줄떡", "밑_줄떡",
        "달걀 삶은것", "달걀_삶은것", "달걀삶은것", "김치\t찌개", "김치　찌개", "김치 찌개", "김치 찌개",
        "김치\u0085찌개", "김치\u001c찌개", "김치​찌개", "김치\n찌개", "😀", "😀스", "😀😀", "A", "a b", "김치 _",
    })
    void query_edges(String q) {
        get(query("q", q, "limit", "20"));
    }

    @Test
    void query_length_counts_code_points() {
        get(query("q", "가".repeat(50)));
        get(query("q", "가".repeat(51)));
        get(query("q", "😀".repeat(50)));
        get(query("q", "😀".repeat(51)));
        get(query("q", " ".repeat(51)));
    }

    @Test
    void word_count_with_mixed_whitespace() {
        String twelve = IntStream.range(0, 12).mapToObj(i -> "가").collect(Collectors.joining("　"));
        get(query("q", twelve));
        get(query("q", twelve + "\t나"));
        get(query("q", twelve + " _"));
    }

    @Test
    void raw_query_string_forms() {
        get(PATH + "?q=%ED%95%A0%EC%9D%B8%25");     // 할인%
        get(PATH + "?q=%EA%B9%80%EC%B9%98+%EC%B0%8C%EA%B0%9C"); // 김치+찌개 (+ 는 공백)
        get(PATH + "?q=%FF");                      // 깨진 UTF-8
        get(PATH + "?q=%EA%B9");                   // 잘린 UTF-8
        get(PATH + "?q");                          // 값 없는 키
        get(PATH + "?q=&q=%EB%B0%A5");             // 같은 키 두 번 — 마지막 값
        get(PATH + "?q=%EB%B0%A5&q=");
        get(PATH + "?q=%EB%B0%A5&limit=1&limit=3");
        get(PATH + "?q=%EB%B0%A5&limit=3&limit=x");
        get(PATH + "?Q=%EB%B0%A5");                // 이름은 대소문자를 가린다
        get(PATH + "?q=%EB%B0%A5;limit=1");
        get(PATH + "?q=%EB%B0%A5&&limit=1&");
        get(PATH + "?q=%EB%B0%A5&extra=1");
        // 올바르지 않은 %XX(%2G)는 JDK URI 가 보내지 못한다 — PythonQueryTest 가 본다
    }

    @Test
    void nul_character() {
        get(PATH + "?q=%00");
        get(PATH + "?q=a%00b");
    }

    // ---- limit 경계 ----

    @ParameterizedTest
    @ValueSource(strings = {
        "0", "1", "20", "21", "-1", "abc", "5.0", "5.00", "5.5", " 5", "5 ", "+5", "05", "", "1e1", "true", "1_0",
        "٥", "0x5", "5.", ".5", "-0", "99999999999999999999", "５",
        "1__0", "+_5", "_5", "5_", "5.0_0", "1_0.0", "-_5", "5_.0", "+", "-", "+-5", "\t5\n", "　5", " 5",
        "\u001c5", "\u00855", "0000000000000000005", "00000000000000000005.0", "5.0.0", "5e0", "05.000", "２0",
        " 5", " 5", "5", "᠎5", "​5", "5 ", " 5", "5", "1_0_0", "-1_0", "0_0_5",
    })
    void limit_edges(String limit) {
        get(query("q", "두부", "limit", limit));
    }

    // ---- 검사 순서: 헤더(401)가 쿼리 검증(422)보다 먼저 ----

    @Test
    void header_wins_over_invalid_params() {
        both("GET", query("q", "두부", "limit", "abc"), Map.of(), null);
        both("GET", PATH, Map.of(), null);
        both("GET", query("q", "_"), Map.of(), null);
        both("GET", query("q", "두부", "limit", "abc"), Map.of("X-User-Id", "not-a-uuid"), null);
        both("GET", query("q", "_"), Map.of("X-User-Id", "not-a-uuid"), null);
        both("GET", query("q", "두부"), Map.of("X-User-Id", "not-a-uuid"), null);
        both("GET", query("q", "두부"), Map.of("X-User-Id", ""), null);
        both("GET", query("q", "두부"), Map.of("X-User-Id", "{00000000-0000-4000-8000-0000000000A1}"), null);
    }

    @Test
    void both_params_invalid() {
        get(PATH + "?limit=abc");
        get(query("q", "", "limit", "0"));
        get(query("q", "가".repeat(51), "limit", "21"));
    }

    @Test
    void other_methods() {
        both("POST", query("q", "두부"), AS_USER, null);
        both("DELETE", PATH, Map.of(), null);
    }
}
