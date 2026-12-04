package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.recording.Recordings;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** users API 3개 — Python {@code backend/app/tests/test_users_api.py} 사례와 경계값을 양쪽에 보내 비교한다. */
class UsersContractTest extends ContractTest {

    @Autowired
    JdbcTemplate jdbc;

    static final Map<String, String> JSON_CT = Map.of("Content-Type", "application/json");

    static Map<String, String> as(String userVar) {
        return Map.of("Content-Type", "application/json", "X-User-Id", "{" + userVar + "}");
    }

    static final String PROFILE = """
            {"nickname":"든든","heightCm":174,"weightKg":78.4,"baselineIntake":650}""";

    Vars created() {
        Vars v = new Vars();
        both("POST", "/api/v1/users/profile", JSON_CT, PROFILE, v).capture(v, "user", "/data/userId");
        return v;
    }

    @Test
    void create_returns_201_wrapped() {
        created();
    }

    @Test
    void get_me() {
        Vars v = created();
        both("GET", "/api/v1/users/me", as("user"), null, v);
    }

    @Test
    void get_me_without_header() {
        both("GET", "/api/v1/users/me", Map.of(), null);
    }

    @Test
    void get_me_malformed_header() {
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", "not-a-uuid"), null);
    }

    @Test
    void get_me_python_style_uuid_forms() {
        // 대문자 · 중괄호 · 하이픈 없는 32자 — Python uuid.UUID 가 받는 모양 (M0 PythonUuid)
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", "{8B6F0C1E-1D2A-4C3B-9E8F-0A1B2C3D4E5F}"), null);
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", "8b6f0c1e1d2a4c3b9e8f0a1b2c3d4e5f"), null);
    }

    @Test
    void get_me_unknown_user() {
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", "00000000-0000-4000-8000-000000000000"), null);
    }

    @Test
    void patch_weight_adds_record() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"weightKg\":77.1}", v);
        both("GET", "/api/v1/users/me", as("user"), null, v);
    }

    @Test
    void patch_partial_keeps_other_fields() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"nickname\":\"새이름\"}", v);
    }

    @Test
    void patch_empty_body_object() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{}", v);
    }

    @Test
    void patch_explicit_nulls() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"nickname\":null,\"heightCm\":null}", v);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"nickname\":\"\",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":0,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":300.1,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":300,\"weightKg\":500,\"baselineIntake\":10000}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":500.01,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":10000.5}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.4}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650,\"weigthKg\":1}",
        "{\"nickname\":123,\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":\"174\",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":true,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.456,\"baselineIntake\":650}",
        "{\"nickname\":null,\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650}",
        "[]", "{", "",
    })
    void create_edge_bodies(String body) {
        both("POST", "/api/v1/users/profile", JSON_CT, body);
    }

    @Test
    void create_nickname_64_code_points_with_emoji() {
        String nick = "😀".repeat(64);
        both("POST", "/api/v1/users/profile", JSON_CT, PROFILE.replace("든든", nick));
        both("POST", "/api/v1/users/profile", JSON_CT, PROFILE.replace("든든", nick + "a"));
    }

    @Test
    void create_wrong_content_type() {
        both("POST", "/api/v1/users/profile", Map.of("Content-Type", "text/plain"), PROFILE);
    }

    @Test
    void create_without_content_type() {
        both("POST", "/api/v1/users/profile", Map.of(), PROFILE);
    }

    @Test
    void patch_typo_field() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"nickName\":\"x\"}", v);
    }

    @Test
    void patch_invalid_value_with_bad_header() {
        both("PATCH", "/api/v1/users/me", Map.of("Content-Type", "application/json"), "{\"heightCm\":-1}");
    }

    @Test
    void method_not_allowed() {
        both("DELETE", "/api/v1/users/me", Map.of(), null);
    }

    // ---- 아래는 브리프 밖에서 더한 경계 ----

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"nickname\":\"a\",\"heightCm\":\"NaN\",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":\"Infinity\",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":\" 174 \",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":\"1e2\",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":\"\",\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":1e2,\"weightKg\":78.4,\"baselineIntake\":\"650\"}",
        "{\"nickname\":\"a\",\"heightCm\":299.96,\"weightKg\":0.001,\"baselineIntake\":0.004}",
        "{\"nickname\":\"a\",\"heightCm\":174.05,\"weightKg\":78.455,\"baselineIntake\":650.005}",
        "{\"nickname\":\" \",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":false,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":[174],\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":{},\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":[\"a\"],\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650}",
        "{\"nickname\":\"a\",\"heightCm\":-0.0,\"weightKg\":78.4,\"baselineIntake\":650}",
        "null", "\"x\"", "1",
    })
    void create_more_edge_bodies(String body) {
        both("POST", "/api/v1/users/profile", JSON_CT, body);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json; charset=utf-8", "application/JSON", "application/vnd.api+json"})
    void create_json_content_type_variants(String contentType) {
        both("POST", "/api/v1/users/profile", Map.of("Content-Type", contentType), PROFILE);
    }

    @Test
    void get_me_empty_header() {
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", ""), null);
    }

    /** FastAPI 순서: JSON 문법(422) → X-User-Id(401) → 본문 검증(422). 헤더 없이 본문만 바꿔 가며 본다. */
    @ParameterizedTest
    @ValueSource(strings = {
        "{", "   ", "{} {}", "{\"nickname\":\"x\"} x", "[", "nul",
        // 아래는 문법은 맞다 → 헤더가 먼저라 401
        "", "{\"heightCm\":NaN}", "{\"heightCm\":-Infinity}", "[]", "null", "{\"nickName\":\"x\"}", "{\"heightCm\":true}",
    })
    void patch_body_without_header(String body) {
        both("PATCH", "/api/v1/users/me", JSON_CT, body);
    }

    @Test
    void patch_broken_json_without_header() {
        both("PATCH", "/api/v1/users/me", JSON_CT, "{");
        both("PATCH", "/api/v1/users/me", Map.of("Content-Type", "application/merge-patch+json"), "{");
        // JSON 계열이 아니면 문법을 보지 않는다 → 401
        both("PATCH", "/api/v1/users/me", Map.of("Content-Type", "text/plain"), "{");
        both("PATCH", "/api/v1/users/me", Map.of(), "{");
    }

    @Test
    void patch_nan_with_header() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"heightCm\":NaN}", v);
        both("PATCH", "/api/v1/users/me", as("user"), "{\"nickname\":\"x\"} {}", v);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650} x",
        "{\"nickname\":\"a\",\"heightCm\":174,\"weightKg\":78.4,\"baselineIntake\":650} {}",
        "{\"nickname\":\"a\",\"heightCm\":NaN,\"weightKg\":78.4,\"baselineIntake\":650}",
        "   ",
    })
    void create_trailing_or_lenient_json(String body) {
        both("POST", "/api/v1/users/profile", JSON_CT, body);
    }

    @Test
    void patch_without_body_with_header() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), null, v);
    }

    @Test
    void patch_invalid_values() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"), "{\"nickname\":\"\"}", v);
        both("PATCH", "/api/v1/users/me", as("user"), "{\"heightCm\":300.1}", v);
        both("PATCH", "/api/v1/users/me", as("user"), "{\"baselineIntake\":0}", v);
        both("PATCH", "/api/v1/users/me", as("user"), "{\"weightKg\":\"77\"}", v);
        both("GET", "/api/v1/users/me", as("user"), null, v);
    }

    @Test
    void patch_unknown_user() {
        both("PATCH", "/api/v1/users/me",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"),
                "{\"nickname\":\"x\"}");
    }

    @Test
    void patch_all_fields() {
        Vars v = created();
        both("PATCH", "/api/v1/users/me", as("user"),
                "{\"nickname\":\"b\",\"heightCm\":160.04,\"weightKg\":60.005,\"baselineIntake\":500.5}", v);
    }

    @Test
    void get_profile_path_is_405() {
        both("GET", "/api/v1/users/profile", Map.of(), null);
    }

    // Caddy 의 path 매처는 대소문자를 가리지 않고 메서드도 보지 않는다 — 아래 요청도 공존 기간에 Java 로 간다.
    @Test
    void options_goes_through_the_same_rules() {
        both("OPTIONS", "/api/v1/users/me", Map.of(), null);
        both("OPTIONS", "/api/v1/users/profile", Map.of(), null);
    }

    // ---- 온보딩 상태 (지운 CrossBackendContractTest 에서 옮김) ----

    /** 프로필 없이 users 행만 있는 사용자 (카카오 콜백 이후 모양) — 기록 없음 200 + null, PROFILE_REQUIRED. 쪽마다 한 명. */
    @Test
    void user_row_without_states() {
        Vars v = new Vars();
        for (Map<String, String> side : sides(v)) {
            UUID id = jdbc.queryForObject("insert into users (id, nickname, baseline_meal_kcal)"
                    + " values (gen_random_uuid(), 'z', 600) returning id", UUID.class);
            side.put("user", id.toString());
        }
        Exchange latest = both("GET", "/api/v1/user-states/latest", Map.of("X-User-Id", "{user}"), null, v);
        Exchange me = both("GET", "/api/v1/users/me", Map.of("X-User-Id", "{user}"), null, v);
        for (var response : List.of(latest.python(), latest.java())) {
            assertThat(response.status()).isEqualTo(200);
            assertThat(response.body().at("/data").isNull()).isTrue();
        }
        for (var response : List.of(me.python(), me.java())) {
            assertThat(response.body().at("/data/onboardingStatus").asString()).isEqualTo("PROFILE_REQUIRED");
        }
    }

    /** 현재 투약 행이 있으면 READY. 투약 행은 쪽마다 SQL 로 깐다 (시작일 = 녹화 시계의 오늘). */
    @Test
    void user_with_current_medication_is_ready() {
        Vars v = created();
        for (Map<String, String> side : sides(v)) {
            jdbc.update("insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                    + " effective_from) values (gen_random_uuid(), ?::uuid, 'WEGOVY', 0.25, 1, 'INITIAL', ?::date)",
                    side.get("user"), Recordings.todayKst().toString());
        }
        Exchange me = both("GET", "/api/v1/users/me", Map.of("X-User-Id", "{user}"), null, v);
        for (var response : List.of(me.python(), me.java())) {
            assertThat(response.body().at("/data/onboardingStatus").asString()).isEqualTo("READY");
        }
    }

    @Test
    void upper_case_path() {
        Vars v = created();
        both("GET", "/API/V1/USERS/ME", as("user"), null, v);
    }
}
