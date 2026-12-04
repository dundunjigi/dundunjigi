package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.recording.Recordings;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * user-states API 2개 — Python {@code test_user_states_api.py} · {@code test_user_states_latest_api.py} 사례와
 * 경계값을 양쪽에 보내 비교한다. 시각 값은 형식만 비교된다 ({@link JsonShape}).
 */
class UserStatesContractTest extends ContractTest {

    static Map<String, String> as(String u) {
        return Map.of("Content-Type", "application/json", "X-User-Id", "{" + u + "}");
    }

    static final String BODY = """
            {"weightKg":78.4,"appetiteLevel":3,"giSymptoms":[{"code":"NAUSEA","severity":"MILD"}],
             "note":"메모","recordedAt":"2026-11-20T09:00:00+09:00"}""";

    Vars user() {
        Vars v = new Vars();
        both("POST", "/api/v1/users/profile", Map.of("Content-Type", "application/json"),
                "{\"nickname\":\"s\",\"heightCm\":170,\"weightKg\":80,\"baselineIntake\":600}", v)
                .capture(v, "user", "/data/userId");
        return v;
    }

    Exchange post(Vars v, String body) {
        return both("POST", "/api/v1/user-states", as("user"), body, v);
    }

    @Test void valid_request_201() { post(user(), BODY); }

    @Test void utc_recorded_at_comes_back_in_kst() {
        post(user(), BODY.replace("2026-11-20T09:00:00+09:00", "2026-11-20T00:00:00Z"));
    }

    @Test void fractional_recorded_at() {
        post(user(), BODY.replace("2026-11-20T09:00:00+09:00", "2026-11-20T09:00:00.12+09:00"));
    }

    @Test void weight_only() { post(user(), "{\"weightKg\":78.4,\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}"); }

    @Test void omitted_recorded_at_uses_now() { post(user(), "{\"weightKg\":78.4}"); } // 시각은 형식만 비교

    @Test void three_decimal_weight_is_stored_value() { post(user(), BODY.replace("78.4", "78.456")); }

    @Test void all_codes_and_severities() {
        post(user(), "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"MILD\"},{\"code\":\"VOMITING\",\"severity\":\"MODERATE\"},"
                + "{\"code\":\"HEARTBURN\",\"severity\":\"SEVERE\"},{\"code\":\"CONSTIPATION\",\"severity\":\"MILD\"},{\"code\":\"DIARRHEA\",\"severity\":\"MILD\"},"
                + "{\"code\":\"BLOATING\",\"severity\":\"MILD\"},{\"code\":\"ABDOMINAL_PAIN\",\"severity\":\"MILD\"}],\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"weightKg\":0}", "{\"weightKg\":-1}", "{\"weightKg\":500.01}", "{\"weightKg\":500}",
        "{\"weightKg\":70,\"appetiteLevel\":0}", "{\"weightKg\":70,\"appetiteLevel\":6}", "{\"weightKg\":70,\"appetiteLevel\":2.5}",
        "{\"weightKg\":70,\"appetiteLevel\":3.0}", "{\"weightKg\":70,\"appetiteLevel\":\"3\"}", "{\"weightKg\":70,\"appetiteLevel\":1}", "{\"weightKg\":70,\"appetiteLevel\":5}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"FEVER\",\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"EXTREME\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"MILD\"},{\"code\":\"NAUSEA\",\"severity\":\"SEVERE\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"MILD\",\"x\":1}]}",
        "{\"weightKg\":70,\"giSymptoms\":null}", "{\"weightKg\":70,\"giSymptoms\":[]}",
        "{\"weightKg\":70,\"unknown\":1}", "{\"appetiteLevel\":3}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2999-01-01T00:00:00Z\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20 09:00:00+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"not-a-date\"}",
        "{\"weightKg\":70,\"recordedAt\":null}",
        "{\"weightKg\":70,\"note\":null}", "{\"weightKg\":70,\"note\":5}",
    })
    void edge_bodies(String body) { post(user(), body); }

    // ---- 아래는 브리프 밖에서 더한 경계 ----

    @ParameterizedTest
    @ValueSource(strings = {
        // appetiteLevel 모양
        "{\"weightKg\":70,\"appetiteLevel\":true}", "{\"weightKg\":70,\"appetiteLevel\":\"3.0\"}",
        "{\"weightKg\":70,\"appetiteLevel\":\" 3 \"}", "{\"weightKg\":70,\"appetiteLevel\":\"2.5\"}",
        "{\"weightKg\":70,\"appetiteLevel\":3e0}", "{\"weightKg\":70,\"appetiteLevel\":null}",
        "{\"weightKg\":70,\"appetiteLevel\":[3]}", "{\"weightKg\":70,\"appetiteLevel\":\"\"}",
        // recordedAt 모양
        "{\"weightKg\":70,\"recordedAt\":1763596800}", "{\"weightKg\":70,\"recordedAt\":1763596800.5}",
        "{\"weightKg\":70,\"recordedAt\":\"1763596800\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+0900\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20t09:00:00z\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00.1234567+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00,5+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+09\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T24:00:00+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-02-30T09:00:00+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:60+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+24:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00-00:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00.123456Z\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00.000+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"20261120T090000Z\"}",
        "{\"weightKg\":70,\"recordedAt\":\" 2026-11-20T09:00:00Z\"}",
        "{\"weightKg\":70,\"recordedAt\":\"\"}", "{\"weightKg\":70,\"recordedAt\":true}",
        "{\"weightKg\":70,\"recordedAt\":{}}",
        "{\"weightKg\":70,\"recordedAt\":\"1763596800.5\"}", "{\"weightKg\":70,\"recordedAt\":-1}",
        "{\"weightKg\":70,\"recordedAt\":1763596800000}", "{\"weightKg\":70,\"recordedAt\":1763596800123.5}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+19:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+09:60\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00.1234567891+09:00\"}",
        "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00.9999999+09:00\"}",
        "{\"weightKg\":70,\"appetiteLevel\":\"3.\"}", "{\"weightKg\":70,\"appetiteLevel\":\"+3\"}",
        "{\"weightKg\":70,\"appetiteLevel\":false}", "{\"weightKg\":70,\"appetiteLevel\":5.000}",
        // fix round 1 — 무한대(1e400 은 double 로 Infinity), 열거형 문자열 엄격, 에포크 문자열, 쓴 연도 0
        "{\"weightKg\":70,\"recordedAt\":1e400}", "{\"weightKg\":70,\"recordedAt\":-1e400}",
        "{\"weightKg\":70,\"appetiteLevel\":1e400}", "{\"weightKg\":70,\"appetiteLevel\":-1e400}",
        "{\"weightKg\":1e400}", "{\"weightKg\":-1e400}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"1\",\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\" NAUSEA\",\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA \",\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\" MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"0\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":0}]}",
        "{\"weightKg\":70,\"recordedAt\":\"1763596800.\"}", "{\"weightKg\":70,\"recordedAt\":\".5\"}",
        "{\"weightKg\":70,\"recordedAt\":\"0000-12-31T20:00:00-09:00\"}",
        // giSymptoms · note · weightKg 모양
        "{\"weightKg\":70,\"giSymptoms\":{}}", "{\"weightKg\":70,\"giSymptoms\":[null]}",
        "{\"weightKg\":70,\"giSymptoms\":[\"NAUSEA\"]}", "{\"weightKg\":70,\"giSymptoms\":\"NAUSEA\"}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"nausea\",\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":null,\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"giSymptoms\":[{\"code\":1,\"severity\":\"MILD\"}]}",
        "{\"weightKg\":70,\"note\":\"\"}", "{\"weightKg\":70,\"note\":true}", "{\"weightKg\":70,\"note\":[\"a\"]}",
        "{\"weightKg\":\"78.4\"}", "{\"weightKg\":null}", "{\"weightKg\":true}", "{\"weightKg\":0.001}",
        "{\"weightKg\":499.996}", "{}", "[]", "null", "{",
    })
    void more_edge_bodies(String body) { post(user(), body); }

    /** PydanticInt 를 core.validation 으로 옮기며 문자열을 PydanticIntString 으로 읽게 된 뒤의 모양 (M2c). */
    @ParameterizedTest
    @ValueSource(strings = {
        "\"0_3\"", "\"+3\"", "\" 3\"", "\"3 \"", "\"\\u00a03\\u00a0\"", "\"\\u30003\"", "\"\\t3\\n\"", "\"3_\"", "\"_3\"", "\"0__3\"",
        "\"+_3\"", "\"03\"", "\"-0\"", "\"3.00\"", "\"3.0_0\"", "\"٣\"", "\"３\"", "\"0x3\"", "\"3e0\"", "\" \"", "\"+\"",
        "\"2_147_483_648\"", "\"4_0\"", "\"0_0_3\"", "\"0__3_\"", "\"0_\"", "\"0__0\"", "\"0__3.0\"",
    })
    void appetite_level_string_shapes(String level) {
        post(user(), "{\"weightKg\":70,\"appetiteLevel\":" + level + "}");
    }

    /**
     * 의도된 차이: UTC 로 0년이 되는 시각. Python 은 처리되지 않은 오류(500)라 따라 하지 않고 Java 는 422 로 막는다.
     * Python 이 고쳐지면(422) 이 테스트를 both(...) 비교로 바꾼다.
     */
    @Test void year_zero_in_utc_python_500_java_422() {
        Vars v = user();
        String body = "{\"weightKg\":70,\"recordedAt\":\"0001-01-01T00:00:00+09:00\"}";
        assertThat(python("POST", "/api/v1/user-states", as("user"), body, v).status()).isEqualTo(500);
        assertThat(java("POST", "/api/v1/user-states", as("user"), body, v).status()).isEqualTo(422);
    }

    /** 소수 6자리를 늘 붙인다 — 정각 초에도 녹화 입력의 {@code <now>} 정규화(소수 자리가 있는 시각만)가 걸리게. */
    private static final DateTimeFormatter NOW_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSXXX");

    @Test void future_within_one_minute_is_accepted() {
        String t = OffsetDateTime.now(Recordings.clock()).plusSeconds(30).format(NOW_FORMAT);
        post(user(), "{\"weightKg\":70,\"recordedAt\":\"" + t + "\"}");
    }

    @Test void future_beyond_tolerance_is_rejected() {
        String t = OffsetDateTime.now(Recordings.clock()).plusMinutes(5).format(NOW_FORMAT);
        post(user(), "{\"weightKg\":70,\"recordedAt\":\"" + t + "\"}");
    }

    @Test void missing_header() {
        both("POST", "/api/v1/user-states", Map.of("Content-Type", "application/json"), BODY);
    }

    @Test void malformed_header() {
        both("POST", "/api/v1/user-states", Map.of("Content-Type", "application/json", "X-User-Id", "x"), BODY);
    }

    @Test void unknown_user() {
        both("POST", "/api/v1/user-states",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"), BODY);
    }

    /** 검증 순서: 헤더(401) → 본문(422) → 사용자(404). */
    @Test void order_of_checks() {
        both("POST", "/api/v1/user-states", Map.of("Content-Type", "application/json"), "{\"weightKg\":0}");
        both("POST", "/api/v1/user-states", Map.of("Content-Type", "application/json"), "{");
        both("POST", "/api/v1/user-states",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"),
                "{\"weightKg\":0}");
        both("POST", "/api/v1/user-states",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"),
                "{\"weightKg\":70,\"recordedAt\":\"2999-01-01T00:00:00Z\"}");
        both("POST", "/api/v1/user-states",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"),
                "{\"weightKg\":70,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"MILD\"},{\"code\":\"NAUSEA\",\"severity\":\"MILD\"}]}");
        both("POST", "/api/v1/user-states",
                Map.of("Content-Type", "application/json", "X-User-Id", "00000000-0000-4000-8000-000000000000"),
                "{\"weightKg\":70,\"appetiteLevel\":2.5}");
    }

    @Test void wrong_content_type() {
        Vars v = user();
        both("POST", "/api/v1/user-states", Map.of("Content-Type", "text/plain", "X-User-Id", "{user}"), BODY, v);
        both("POST", "/api/v1/user-states", Map.of("X-User-Id", "{user}"), BODY, v);
    }

    // ── 지난주 대비 체중 (컷오프 = recordedAt 의 KST 날짜 − 6일 00:00 KST) ──
    @Test void weight_change_against_last_week_boundary() {
        Vars v = user(); // 프로필 체중 80 은 지금 시각 — 과거 recordedAt 기준으론 "이후" 라 비교 대상이 아니다
        post(v, "{\"weightKg\":80,\"recordedAt\":\"2026-11-13T23:59:59+09:00\"}");   // 11-20 기준 컷오프(11-14 00:00) 미만
        post(v, "{\"weightKg\":79,\"recordedAt\":\"2026-11-14T00:00:00+09:00\"}");   // 컷오프 당일 — 비교 대상 아님
        post(v, "{\"weightKg\":78.35,\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}"); // 78.35 − 80 = −1.65 → −1.7 (HALF_UP)
    }

    @Test void weight_change_uses_kst_date_of_utc_input() {
        Vars v = user();
        post(v, "{\"weightKg\":81.05,\"recordedAt\":\"2026-11-13T14:59:59Z\"}");   // KST 11-13 23:59:59
        post(v, "{\"weightKg\":79,\"recordedAt\":\"2026-11-13T15:00:00Z\"}");      // KST 11-14 00:00 — 컷오프 당일
        post(v, "{\"weightKg\":80,\"recordedAt\":\"2026-11-19T15:30:00Z\"}");      // KST 11-20 00:30 → 80 − 81.05 = −1.05 → −1.1
        post(v, "{\"appetiteLevel\":2,\"weightKg\":81.1,\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}"); // +0.05 → 0.1
    }

    @Test void no_baseline_gives_null_change() {
        post(user(), "{\"weightKg\":70,\"recordedAt\":\"2020-01-01T00:00:00Z\"}");
    }

    // ── latest ──
    @Test void latest_without_records_after_profile() {
        Vars v = user();
        both("GET", "/api/v1/user-states/latest", as("user"), null, v);
    }

    @Test void latest_picks_latest_recorded_at_not_latest_insert() {
        Vars v = user();
        post(v, "{\"weightKg\":70,\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}");
        post(v, "{\"weightKg\":71,\"recordedAt\":\"2026-11-19T09:00:00+09:00\"}");
        both("GET", "/api/v1/user-states/latest", as("user"), null, v);
    }

    @Test void latest_returns_full_record_with_change() {
        Vars v = user();
        post(v, "{\"weightKg\":80,\"recordedAt\":\"2026-11-01T09:00:00+09:00\"}");
        post(v, BODY);
        both("GET", "/api/v1/user-states/latest", as("user"), null, v);
    }

    @Test void latest_missing_header() { both("GET", "/api/v1/user-states/latest", Map.of(), null); }

    @Test void latest_malformed_header() {
        both("GET", "/api/v1/user-states/latest", Map.of("X-User-Id", "nope"), null);
    }

    @Test void latest_unknown_user() {
        both("GET", "/api/v1/user-states/latest", Map.of("X-User-Id", "00000000-0000-4000-8000-000000000000"), null);
    }

    @Test void methods_not_allowed() {
        both("GET", "/api/v1/user-states", Map.of(), null);
        both("POST", "/api/v1/user-states/latest", Map.of(), null);
    }

    // Caddy 의 path 매처는 메서드를 보지 않는다 — OPTIONS 도 공존 기간에 Java 로 간다.
    @Test void options_goes_through_the_same_rules() {
        both("OPTIONS", "/api/v1/user-states", Map.of(), null);
        both("OPTIONS", "/api/v1/user-states/latest", Map.of(), null);
    }
}
