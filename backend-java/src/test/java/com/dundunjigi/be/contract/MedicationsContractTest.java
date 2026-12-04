package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.contract.Exchange.Response;
import com.dundunjigi.be.support.recording.Recordings;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 투약 API 4개 — Python {@code test_medications_api.py} · {@code test_medication_service.py} 사례와 경계값을 양쪽에 보내 비교한다.
 *
 * <p>쓰기는 쪽마다 다른 사용자다. 과거 날짜 이력은 POST 로 만들 수 없어(같은 날 재등록 409) 두 사용자에게 같은 행을 SQL 로
 * 깐다 ({@link #seed}). PATCH 뒤에는 응답만이 아니라 <b>저장된 행</b>도 양쪽이 같은지 본다 ({@link #sameRows}) — 캐스케이드가
 * 쓴 단계 · 회차는 나중에 대시보드가 읽는다.
 *
 * <p>"오늘" 은 녹화 시계의 KST 날짜다 ({@link Recordings#todayKst()}) — 재생에서는 녹화한 날이다. 녹화를 KST 자정을 끼고
 * 하면 두 요청 사이에 날짜가 바뀌어 흔들릴 수 있다.
 */
class MedicationsContractTest extends ContractTest {

    static final String PATH = "/api/v1/medications";
    static final String GHOST = "00000000-0000-4000-8000-000000000000";

    @Autowired
    JdbcTemplate jdbc;

    static Map<String, String> as(String u) {
        return Map.of("Content-Type", "application/json", "X-User-Id", "{" + u + "}");
    }

    static LocalDate today() {
        return Recordings.todayKst();
    }

    static String daysAgo(int days) {
        return today().minusDays(days).toString();
    }

    Vars user() {
        Vars v = new Vars();
        both("POST", "/api/v1/users/profile", Map.of("Content-Type", "application/json"),
                "{\"nickname\":\"m\",\"heightCm\":170,\"weightKg\":80,\"baselineIntake\":600}", v)
                .capture(v, "user", "/data/userId");
        return v;
    }

    Exchange post(Vars v, String body) {
        return both("POST", PATH, as("user"), body, v);
    }

    Exchange patch(Vars v, String record, String body) {
        return both("PATCH", PATH + "/{" + record + "}", as("user"), body, v);
    }

    Exchange current(Vars v) {
        return both("GET", PATH + "/current", as("user"), null, v);
    }

    Exchange events(Vars v) {
        return both("GET", PATH + "/dose-events", as("user"), null, v);
    }

    /** 사용자 + 06-14 시작 위고비 1.0 등록. 그 행 id 를 {@code {rec}} 로. */
    Vars registered() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"2026-06-14\"}").capture(v, "rec", "/data/medicationId");
        return v;
    }

    /** 한 구간. stage 는 Python 테스트의 {@code _history} 처럼 기본 TITRATION — 낡은 판정을 박아 둘 때 바꾼다. */
    record Period(String dose, String from, String drug, String stage) {
        Period(String dose, String from) {
            this(dose, from, "위고비", "TITRATION");
        }

        Period(String dose, String from, String drug) {
            this(dose, from, drug, "TITRATION");
        }

        Period stage(String s) {
            return new Period(dose, from, drug, s);
        }
    }

    /**
     * 양쪽 사용자에게 같은 구간들을 깐다 (Python {@code _history} 와 같다: injection_count = 순번, 앞 구간은 다음 시작 전날 닫힘).
     * 행 id 는 오래된 순으로 {@code {r0}} {@code {r1}} …
     */
    void seed(Vars v, Period... periods) {
        for (Map<String, String> side : sides(v)) {
            String user = side.get("user");
            for (int i = 0; i < periods.length; i++) {
                Period p = periods[i];
                String to = i + 1 < periods.length ? LocalDate.parse(periods[i + 1].from()).minusDays(1).toString() : null;
                jdbc.update("insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                                + " effective_from, effective_to) values (gen_random_uuid(), ?::uuid, ?, ?::numeric, ?,"
                                + " ?::medication_stage, ?::date, ?::date)",
                        user, p.drug(), p.dose(), i + 1, p.stage(), p.from(), to);
            }
            List<String> ids = jdbc.queryForList("select id::text from medication_records where user_id = ?::uuid"
                    + " order by effective_from, created_at", String.class, user);
            for (int i = 0; i < ids.size(); i++) {
                side.put("r" + i, ids.get(i));
            }
        }
    }

    List<String> rows(String user) {
        return jdbc.query("select drug_name, dose_mg::text, injection_count, stage::text, effective_from::text,"
                        + " effective_to::text from medication_records where user_id = ?::uuid order by effective_from, created_at",
                (rs, n) -> String.join("|", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), String.valueOf(rs.getString(6))),
                user);
    }

    /** 저장된 행이 양쪽 같다 (id · 시각 제외). Python 쪽은 녹화한 행이다. */
    void sameRows(Vars v) {
        sameAsPython("rows", v, side -> rows(side.get("user")));
    }

    // ── POST /medications ─────────────────────────────────────

    @Test void post_started_today() { post(user(), "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + today() + "\"}"); }

    @Test void post_past_start_counts_doses() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + daysAgo(70) + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5}"); // 오늘 올림 — 오늘 회차(11)가 박힌다
        sameRows(v);
        current(v);
        events(v);
    }

    @Test void post_next_dose_is_computed() { post(user(), "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + daysAgo(3) + "\"}"); }

    @Test void post_without_started_at_uses_today() { post(user(), "{\"drugName\":\"마운자로\",\"doseMg\":2.5}"); }

    @Test void same_dose_reports_no_change() {
        Vars v = user();
        String body = "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"2026-09-01\"}";
        post(v, body);
        post(v, body);
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":\"0.250\"}"); // 자릿수가 달라도 같은 용량
        events(v);
        sameRows(v);
    }

    @Test void dose_increase_and_decrease_report_events() {
        Vars v = user();
        String started = daysAgo(14);
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"" + started + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5,\"startedAt\":\"" + started + "\"}");
        current(v);
        events(v);
        sameRows(v);
    }

    @Test void moving_start_date_is_409_even_when_future() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + daysAgo(30) + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5,\"startedAt\":\"" + today() + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5,\"startedAt\":\"" + today().plusDays(7) + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + daysAgo(29) + "\"}"); // 같은 용량이어도 409
        sameRows(v);
    }

    @Test void same_day_re_registration_is_409() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"" + today() + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5,\"startedAt\":\"" + today() + "\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.5}");
        events(v);
        sameRows(v);
    }

    @Test void future_start_on_first_registration_is_422() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"2099-01-01\"}");
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"" + today().plusDays(1) + "\"}");
        sameRows(v);
    }

    @Test void post_after_seeded_history_drug_switch_and_increase() {
        Vars v = user();
        seed(v, new Period("1.7", "2026-06-14"), new Period("2.4", "2026-07-12"));
        post(v, "{\"drugName\":\"마운자로\",\"doseMg\":2.5}"); // 약물 전환 — MAINTAIN
        events(v);
        sameRows(v);
        Vars w = user();
        seed(w, new Period("1.7", "2026-06-14"), new Period("2.4", "2026-07-12"));
        post(w, "{\"drugName\":\"위고비\",\"doseMg\":5.0}"); // 같은 약 증량 — INCREASE
        events(w);
        sameRows(w);
    }

    @Test void resending_same_dose_restages_the_stored_row() {
        Vars v = user();
        seed(v, new Period("0.5", daysAgo(56)), new Period("1.0", daysAgo(28)));
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0}"); // 5회차 — 정착, 저장값 TITRATION → MAINTENANCE
        sameRows(v);
    }

    @Test void reduction_on_a_later_day() {
        Vars v = user();
        seed(v, new Period("1.7", daysAgo(28)));
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0}");
        sameRows(v);
    }

    @Test void post_header_and_user_errors() {
        String body = "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"2026-03-02\"}";
        both("POST", PATH, Map.of("Content-Type", "application/json"), body);
        both("POST", PATH, Map.of("Content-Type", "application/json", "X-User-Id", "x"), body);
        both("POST", PATH, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), body);
        assertThat(jdbc.queryForObject("select count(*) from medication_records where user_id = ?::uuid", Long.class, GHOST))
                .isZero();
        // 순서: 헤더(401) → 본문(422) → 사용자(404) → 미래 시작일(422)
        both("POST", PATH, Map.of("Content-Type", "application/json"), "{\"drugName\":\"x\"}");
        both("POST", PATH, Map.of("Content-Type", "application/json"), "{");
        both("POST", PATH, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"drugName\":\"x\"}");
        both("POST", PATH, Map.of("Content-Type", "application/json", "X-User-Id", GHOST),
                "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"2099-01-01\"}");
    }

    @Test void wrong_content_type() {
        Vars v = user();
        String body = "{\"drugName\":\"위고비\",\"doseMg\":0.25}";
        both("POST", PATH, Map.of("Content-Type", "text/plain", "X-User-Id", "{user}"), body, v);
        both("POST", PATH, Map.of("X-User-Id", "{user}"), body, v);
        both("POST", PATH, Map.of("Content-Type", "application/json", "X-User-Id", "{user}"), null, v);
    }

    /** 본문 모양 — 쓰기가 일어나는 것도 있어 사례마다 새 사용자다. */
    @ParameterizedTest
    @ValueSource(strings = {
        // drugName
        "{\"drugName\":\"오젬픽\",\"doseMg\":1.0}", "{\"drugName\":\"WEGOVY\",\"doseMg\":1}", "{\"drugName\":\" 위고비\",\"doseMg\":1}",
        "{\"drugName\":1,\"doseMg\":1}", "{\"drugName\":null,\"doseMg\":1}", "{\"doseMg\":1}", "{\"drugName\":[\"위고비\"],\"doseMg\":1}",
        // doseMg 모양
        "{\"drugName\":\"위고비\",\"doseMg\":\"0.25\"}", "{\"drugName\":\"위고비\",\"doseMg\":1}", "{\"drugName\":\"위고비\",\"doseMg\":\"1.2500\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":1.2500}", "{\"drugName\":\"위고비\",\"doseMg\":0.2555}", "{\"drugName\":\"위고비\",\"doseMg\":\"NaN\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"Infinity\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"inf\"}", "{\"drugName\":\"위고비\",\"doseMg\":1e400}",
        "{\"drugName\":\"위고비\",\"doseMg\":1e-1}", "{\"drugName\":\"위고비\",\"doseMg\":\"1e-1\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"1E1\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":2.5e-3}", "{\"drugName\":\"위고비\",\"doseMg\":true}", "{\"drugName\":\"위고비\",\"doseMg\":\" 0.5 \"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"+0.5\"}", "{\"drugName\":\"위고비\",\"doseMg\":\".5\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"5.\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"1_0\"}", "{\"drugName\":\"위고비\",\"doseMg\":999.999}", "{\"drugName\":\"위고비\",\"doseMg\":1000}",
        "{\"drugName\":\"위고비\",\"doseMg\":0}", "{\"drugName\":\"위고비\",\"doseMg\":-1}", "{\"drugName\":\"위고비\",\"doseMg\":-0.0}",
        "{\"drugName\":\"위고비\",\"doseMg\":0.0001}", "{\"drugName\":\"위고비\",\"doseMg\":0.30000000000000004}",
        "{\"drugName\":\"위고비\",\"doseMg\":1.0000000000000000001}", "{\"drugName\":\"위고비\",\"doseMg\":\"0.0010\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"1000.0\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"999.9990\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"999.9991\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"١\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"0x10\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"  \"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"\"}", "{\"drugName\":\"위고비\",\"doseMg\":[1]}", "{\"drugName\":\"위고비\",\"doseMg\":null}",
        "{\"drugName\":\"위고비\"}", "{\"drugName\":\"위고비\",\"doseMg\":100000000000000000000000}", "{\"drugName\":\"위고비\",\"doseMg\":\"1e-99999999999\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"1__0\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"_1\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"1.5e-3\"}",
        // snake_case 이름 (populate_by_name) · 둘 다 오면 별칭이 이긴다 · 모르는 필드
        "{\"drug_name\":\"위고비\",\"dose_mg\":1}", "{\"drug_name\":\"위고비\",\"doseMg\":1,\"started_at\":\"2026-01-05\"}",
        "{\"doseMg\":0.5,\"dose_mg\":1,\"drugName\":\"위고비\"}", "{\"dose_mg\":1,\"doseMg\":0.5,\"drugName\":\"위고비\"}",
        "{\"doseMg\":0.5,\"dose_mg\":0.5,\"drugName\":\"위고비\"}", "{\"doseMg\":0.5,\"dose_mg\":null,\"drugName\":\"위고비\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":1,\"startedAt\":null,\"started_at\":null}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"1_\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"_\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"1e_1\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":\"_inf\"}", "{\"drugName\":\"위고비\",\"doseMg\":\"1.e1\"}", "{\"drugName\":\"위고비\",\"doseMg\":\".\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAtt\":\"2026-06-14\"}", "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"stage\":\"INITIAL\"}",
        "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"DrugName\":\"x\"}", "{\"drugName\":\"위고비\",\"doseMg\":1,\"doseMg\":2}",
        // 본문 자체
        "{}", "[]", "null", "\"x\"", "1", "{",
    })
    void post_bodies(String body) { post(user(), body); }

    /** startedAt — pydantic date (lax): 날짜 · 0시 정각 datetime · Unix 시각. 받는 값은 전부 과거라 첫 등록이 된다. */
    @ParameterizedTest
    @ValueSource(strings = {
        "\"2026-01-05\"", "\"2026-01-05T00:00:00\"", "\"2026-01-05T00:00:00Z\"", "\"2026-01-05T00:00:00+09:00\"",
        "\"2026-01-05T01:00:00\"", "\"2026-01-05T00:00:00.000\"", "\"2026-01-05 00:00\"", "\"2026-01-05_00:00:00\"",
        "\"2026-01-05t00:00:00\"", "\"2026-01-05T00:00:00.000001\"", "\"2026-01-05T00:00:00.0000001\"", "\"2026-01-05T00:00:00,0\"",
        "\"2026-01-05T00:00:00-00:00\"", "\"2026-01-05T00:00:00+0900\"", "\"2026-01-05T00:00:00+23:59\"", "\"2026-01-05T00:00:00+24:00\"",
        "\"2026-01-05T00:00:00+09\"", "\"2026-01-05T00\"", "\"2026-01-05T24:00:00\"", "\"2026-01-05T00:00:60\"", "\"2026-01-05Z\"",
        "1767571200", "1767571201", "\"1767571200\"", "1767571200000", "1767571200.0", "1767571200.5", "0", "-86400", "-1",
        "\"+1767571200\"", "\" 1767571200\"", "\"1767571200.\"", "\"1.7675712e9\"", "\"86400e0\"", "86400e0", "\".0\"", "\"-0\"",
        "20000000000", "19999872000", "-62135596800000", "-62135683200000", "99999999999999999", "1e400",
        "\"2026-02-30\"", "\"2024-02-29\"", "\"2026-1-5\"", "\"20260105\"", "\"0000-01-01\"", "\"0001-01-01\"", "\" 2026-01-05\"",
        "\"2026-01-05 \"", "\"\"", "\"nan\"", "true", "[]", "{}", "null", "\"9999-12-31\"", "\"+2026-01-05\"", "\"2026-13-01\"",
    })
    void post_started_at_shapes(String startedAt) {
        post(user(), "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":" + startedAt + "}");
    }

    @Test void methods_and_paths() {
        both("GET", PATH, Map.of(), null);
        both("PUT", PATH, Map.of(), null);
        both("POST", PATH + "/current", Map.of(), null);
        both("POST", PATH + "/dose-events", Map.of(), null);
        both("GET", PATH + "/00000000-0000-4000-8000-000000000000", Map.of(), null);
        both("DELETE", PATH + "/00000000-0000-4000-8000-000000000000", Map.of(), null);
        both("OPTIONS", PATH, Map.of(), null);
        both("OPTIONS", PATH + "/current", Map.of(), null);
        both("OPTIONS", PATH + "/dose-events", Map.of(), null);
        both("OPTIONS", PATH + "/00000000-0000-4000-8000-000000000000", Map.of(), null);
        both("GET", PATH + "/current/x", Map.of(), null);
    }

    // ── GET /medications/current ──────────────────────────────

    @Test void current_matches_post() {
        Vars v = registered();
        current(v);
    }

    @Test void current_before_registration_is_409() { current(user()); }

    @Test void current_header_and_user_errors() {
        both("GET", PATH + "/current", Map.of(), null);
        both("GET", PATH + "/current", Map.of("X-User-Id", "nope"), null);
        both("GET", PATH + "/current", Map.of("X-User-Id", GHOST), null);
    }

    @Test void current_is_scoped_to_the_caller() {
        registered();
        current(user());
    }

    @Test void current_restages_as_days_pass() {
        Vars v = user();
        seed(v, new Period("1.0", today().minusWeeks(20).toString()));
        current(v);
        sameRows(v); // 조회는 쓰지 않는다 (저장값 TITRATION 그대로)
    }

    @Test void current_escalation_over_several_rows() {
        Vars v = user();
        seed(v, new Period("0.25", daysAgo(84)), new Period("0.5", daysAgo(56)), new Period("1.0", daysAgo(28)),
                new Period("1.7", daysAgo(3)));
        current(v);
        events(v);
    }

    @Test void current_reduced_then_released_after_streak() {
        Vars reduced = user();
        seed(reduced, new Period("1.7", daysAgo(63)), new Period("1.0", daysAgo(27))); // 4회차 — 아직 감량기
        current(reduced);
        Vars released = user();
        seed(released, new Period("1.7", daysAgo(63)), new Period("1.0", daysAgo(28))); // 5회차 — 정착
        current(released);
    }

    @Test void current_settled_same_dose_is_maintenance() {
        Vars v = user();
        seed(v, new Period("0.5", daysAgo(100)), new Period("1.0", daysAgo(35)));
        current(v);
    }

    @Test void current_drug_switch_and_switch_back() {
        Vars v = user();
        seed(v, new Period("1.7", daysAgo(90)), new Period("5.0", daysAgo(60), "마운자로"), new Period("1.0", daysAgo(10)));
        current(v);
        events(v);
    }

    // ── GET /medications/dose-events ──────────────────────────

    @Test void dose_events_empty_before_registration() { events(user()); }

    @Test void dose_events_header_and_user_errors() {
        both("GET", PATH + "/dose-events", Map.of(), null);
        both("GET", PATH + "/dose-events", Map.of("X-User-Id", GHOST), null);
    }

    @Test void dose_events_oldest_first_with_directions() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"), new Period("1.0", "2026-08-09"),
                new Period("0.5", "2026-09-06"));
        events(v);
    }

    @Test void dose_events_drug_change_has_no_comparison_basis() {
        Vars v = user();
        seed(v, new Period("1.7", "2026-06-14"), new Period("2.4", "2026-07-12"), new Period("2.5", "2026-08-09", "마운자로"));
        events(v);
        Vars w = user();
        seed(w, new Period("10.0", "2026-06-14", "마운자로"), new Period("15.0", "2026-07-12", "마운자로"),
                new Period("2.4", "2026-08-09"));
        events(w);
    }

    @Test void dose_events_are_scoped_to_the_caller() {
        registered();
        events(user());
    }

    // ── PATCH /medications/{recordId} ─────────────────────────

    @Test void correction_updates_in_place() {
        Vars v = registered();
        patch(v, "rec", "{\"doseMg\":0.5}");
        events(v);
        sameRows(v);
    }

    @Test void correction_restages_the_row() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":0.25,\"startedAt\":\"2026-06-14\"}").capture(v, "rec", "/data/medicationId");
        patch(v, "rec", "{\"doseMg\":2.4}");
        sameRows(v);
    }

    @Test void correcting_a_past_row() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"));
        patch(v, "r0", "{\"doseMg\":0.3}");
        events(v);
        sameRows(v);
    }

    @Test void effective_from_overlapping_previous_is_409_and_boundary_is_ok() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"));
        patch(v, "r1", "{\"effectiveFrom\":\"2026-07-01\"}");
        patch(v, "r1", "{\"effectiveFrom\":\"2026-07-11\"}");
        patch(v, "r1", "{\"effectiveFrom\":\"2026-07-12\"}");
        patch(v, "r1", "{\"effectiveFrom\":\"2026-07-20\"}");
        sameRows(v);
    }

    @Test void effective_from_in_the_future_is_409() {
        Vars v = registered();
        patch(v, "rec", "{\"effectiveFrom\":\"" + today().plusDays(1) + "\"}");
        patch(v, "rec", "{\"effectiveFrom\":\"" + today() + "\"}"); // 오늘은 된다 — 회차가 1 로 다시 계산된다
        sameRows(v);
    }

    @Test void closed_period_cannot_be_inverted() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"));
        patch(v, "r0", "{\"effectiveFrom\":\"2026-07-12\"}");
        patch(v, "r0", "{\"effectiveFrom\":\"2026-07-11\"}");
        sameRows(v);
    }

    @Test void moving_first_row_leaves_neighbours_and_recounts() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"));
        patch(v, "r0", "{\"effectiveFrom\":\"2026-06-20\"}");
        sameRows(v);
    }

    @Test void max_backdate_boundary() {
        Vars v = registered();
        patch(v, "rec", "{\"effectiveFrom\":\"1900-01-01\"}");
        patch(v, "rec", "{\"effectiveFrom\":\"" + today().minusDays(1826) + "\"}");
        patch(v, "rec", "{\"effectiveFrom\":\"" + today().minusDays(1825) + "\"}");
        sameRows(v);
        current(v);
    }

    @Test void moving_first_row_recomputes_every_injection_count() {
        Vars v = user();
        LocalDate base = today().minusDays(70);
        seed(v, new Period("0.25", base.toString()), new Period("0.5", base.plusDays(28).toString()),
                new Period("1.0", base.plusDays(56).toString()));
        patch(v, "r0", "{\"effectiveFrom\":\"" + base.minusDays(70) + "\"}");
        sameRows(v);
        current(v);
    }

    @Test void past_row_is_not_compared_against_later_rows() {
        Vars v = user();
        seed(v, new Period("0.5", "2026-06-14"), new Period("2.4", "2026-07-12"));
        patch(v, "r0", "{\"doseMg\":1.0}");
        sameRows(v);
    }

    @Test void closed_row_counts_doses_only_within_its_period() {
        Vars v = user();
        seed(v, new Period("1.0", "2026-06-14"), new Period("1.7", "2026-07-12"));
        patch(v, "r0", "{\"doseMg\":1.0}");
        sameRows(v);
    }

    /** A 1.0 → B 0.5 (감량). A 를 0.25 로 고치면 B 가 증량이 되어 저장된 단계도 바뀐다 — stageChanged 도 참. */
    @Test void cascade_restages_later_rows() {
        Vars v = user();
        seed(v, new Period("1.0", daysAgo(35)).stage("INITIAL"), new Period("0.5", daysAgo(7)).stage("REDUCED"));
        patch(v, "r0", "{\"doseMg\":0.25}");
        sameRows(v);
        current(v);
    }

    @Test void cascade_from_long_past_reduction() {
        Vars v = user();
        seed(v, new Period("1.0", "2026-06-14").stage("TITRATION"), new Period("0.5", "2026-07-12").stage("REDUCED"),
                new Period("1.7", "2026-08-09"));
        patch(v, "r0", "{\"doseMg\":0.25}");
        sameRows(v);
    }

    @Test void moving_a_row_earlier_restages_later_rows() {
        Vars v = user();
        seed(v, new Period("1.0", daysAgo(35)), new Period("0.5", daysAgo(7)).stage("INITIAL"));
        patch(v, "r0", "{\"effectiveFrom\":\"" + daysAgo(60) + "\"}");
        sameRows(v);
    }

    @Test void moving_a_middle_row_later_and_earlier() {
        Vars v = user();
        seed(v, new Period("0.25", daysAgo(100)), new Period("0.5", daysAgo(70)), new Period("1.0", daysAgo(30)));
        patch(v, "r1", "{\"effectiveFrom\":\"" + daysAgo(40) + "\"}");
        sameRows(v);
        patch(v, "r1", "{\"effectiveFrom\":\"" + daysAgo(31) + "\"}");
        patch(v, "r1", "{\"effectiveFrom\":\"" + daysAgo(30) + "\"}");
        sameRows(v);
    }

    @Test void correcting_drug_name() {
        Vars v = registered();
        patch(v, "rec", "{\"drugName\":\"마운자로\",\"doseMg\":5.0}");
        patch(v, "rec", "{\"drugName\":\"마운자로\"}");
        sameRows(v);
    }

    @Test void neighbour_equal_is_409() {
        Vars v = user();
        seed(v, new Period("0.25", "2026-06-14"), new Period("0.5", "2026-07-12"), new Period("1.0", "2026-08-09"));
        patch(v, "r1", "{\"doseMg\":1.0}");
        patch(v, "r1", "{\"doseMg\":\"0.250\"}");
        patch(v, "r1", "{\"doseMg\":0.75,\"effectiveFrom\":\"2026-06-01\"}"); // 날짜 검사가 이웃 검사보다 먼저
        patch(v, "r1", "{\"doseMg\":0.75}");
        events(v);
        sameRows(v);
    }

    @Test void drug_name_cannot_collide_with_a_neighbour() {
        Vars v = user();
        seed(v, new Period("2.4", "2026-06-14"), new Period("2.4", "2026-07-12", "마운자로"));
        patch(v, "r1", "{\"drugName\":\"위고비\",\"doseMg\":2.4}");
        patch(v, "r1", "{\"drugName\":\"마운자로\",\"doseMg\":2.4}"); // 자기 자신과 같은 값 — 이웃이 아니다
        sameRows(v);
    }

    @Test void injection_count_correction() {
        Vars v = user();
        post(v, "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"" + daysAgo(70) + "\"}").capture(v, "rec", "/data/medicationId");
        patch(v, "rec", "{\"injectionCount\":9}"); // 계산값 11 이 아니라 9
        sameRows(v);
        patch(v, "rec", "{\"doseMg\":0.5}"); // 회차를 안 주면 다시 계산된다
        sameRows(v);
        patch(v, "rec", "{\"effectiveFrom\":\"" + today() + "\"}");
        sameRows(v);
    }

    @Test void patch_not_found_and_scope() {
        Vars v = registered();
        Vars other = user();
        other.put("rec", v.python.get("rec"), v.java.get("rec"));
        // 남의 행 — 404 NOT_FOUND. 메시지에 쪽마다 다른 id 가 들어가 both 대신 따로 본다.
        for (Response r : List.of(python("PATCH", PATH + "/{rec}", as("user"), "{\"doseMg\":0.5}", other),
                java("PATCH", PATH + "/{rec}", as("user"), "{\"doseMg\":0.5}", other))) {
            assertThat(r.status()).isEqualTo(404);
            assertThat(r.body().at("/error/code").asString()).isEqualTo("NOT_FOUND");
        }
        assertThat(java("PATCH", PATH + "/{rec}", as("user"), "{\"doseMg\":0.5}", other).body().at("/error/message")
                .asString()).isEqualTo("medication " + v.java.get("rec") + " 를 찾을 수 없습니다.");
        sameRows(v);
        other.put("ghost", "12345678-1234-4234-8234-123456789abc", "12345678-1234-4234-8234-123456789abc");
        patch(other, "ghost", "{\"doseMg\":0.5}");
        other.put("upper", "12345678-1234-4234-8234-123456789ABC", "12345678-1234-4234-8234-123456789ABC");
        patch(other, "upper", "{\"doseMg\":0.5}"); // 메시지의 id 는 정규화된 소문자
    }

    @Test void patch_header_user_and_order() {
        String id = "/12345678-1234-4234-8234-123456789abc";
        both("PATCH", PATH + id, Map.of("Content-Type", "application/json"), "{\"doseMg\":0.5}");
        both("PATCH", PATH + id, Map.of("Content-Type", "application/json", "X-User-Id", "bad"), "{\"doseMg\":0.5}");
        both("PATCH", PATH + id, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"doseMg\":0.5}");
        // 순서: 문법(422) → 헤더(401) → 경로 · 본문(422) → 사용자(404) → 행(404)
        both("PATCH", PATH + "/nope", Map.of("Content-Type", "application/json"), "{\"doseMg\":0.5}");
        both("PATCH", PATH + "/nope", Map.of("Content-Type", "application/json"), "{");
        both("PATCH", PATH + "/nope", Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"doseMg\":0.5}");
        both("PATCH", PATH + id, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{}");
        both("PATCH", PATH + "/current", Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"doseMg\":0.5}");
        both("PATCH", PATH, Map.of("Content-Type", "application/json", "X-User-Id", GHOST), "{\"doseMg\":0.5}");
    }

    /** 경로 id 모양 — pydantic UUID 가 받는 것(대문자 · 하이픈 없음 · 중괄호 · urn)과 아닌 것. */
    @Test void patch_path_uuid_forms() {
        Vars v = registered();
        List<String> forms = List.of("upper", "simple", "braced", "urn", "bracedSimple", "spaced", "URN", "trailing");
        Map<String, UnaryOperator<String>> f = Map.of(
                "upper", s -> s.toUpperCase(Locale.ROOT),
                "simple", s -> s.replace("-", ""),
                "braced", s -> "%7B" + s + "%7D",
                "urn", s -> "urn:uuid:" + s,
                "bracedSimple", s -> "%7B" + s.replace("-", "") + "%7D",
                "spaced", s -> "%20" + s,
                "URN", s -> "URN:UUID:" + s,
                "trailing", s -> s + "0");
        for (int i = 0; i < forms.size(); i++) {
            String name = forms.get(i);
            v.put(name, f.get(name).apply(v.python.get("rec")), f.get(name).apply(v.java.get("rec")));
            patch(v, name, "{\"injectionCount\":" + (i + 2) + "}");
        }
        sameRows(v);
    }

    /** 정정 본문 모양. 하나뿐인 행이라 이웃 409 는 없다. */
    @ParameterizedTest
    @ValueSource(strings = {
        "{}", "{\"injectionCount\":1}", "{\"injectionCount\":0}", "{\"injectionCount\":\"3\"}", "{\"injectionCount\":3.0}",
        "{\"injectionCount\":2.5}", "{\"injectionCount\":true}", "{\"injectionCount\":false}", "{\"injectionCount\":\"1_0\"}",
        "{\"injectionCount\":\" 3 \"}", "{\"injectionCount\":\"3.0\"}", "{\"injectionCount\":1e400}", "{\"injectionCount\":3e0}",
        "{\"injectionCount\":null}", "{\"injectionCount\":\"+3\"}", "{\"injectionCount\":\"٣\"}", "{\"injectionCount\":\"3.\"}",
        "{\"injectionCount\":-1}", "{\"injectionCount\":[1]}", "{\"injectionCount\":2147483647}",
        "{\"drugName\":null}", "{\"drugName\":\"위고비\"}", "{\"drugName\":\"위고비\",\"doseMg\":null}",
        "{\"doseMg\":null,\"injectionCount\":2}", "{\"drugName\":null,\"doseMg\":null,\"injectionCount\":null,\"effectiveFrom\":null}",
        "{\"doseMg\":0.5}", "{\"doseMg\":0}", "{\"doseMg\":-1}", "{\"doseMg\":0.2555}", "{\"doseMg\":\"0.5\"}", "{\"doseMg\":1000}",
        "{\"x\":1,\"doseMg\":0.5}", "{\"doseMgg\":0.5}", "{\"dose_mg\":0.5}", "{\"injection_count\":2}", "{\"effective_from\":\"2026-07-01\"}",
        "{\"doseMg\":0.5,\"dose_mg\":2}", "{\"drugName\":\"위고비\",\"drug_name\":\"마운자로\",\"doseMg\":2}",
        "{\"drugName\":\"오젬픽\",\"doseMg\":1}", "{\"drugName\":\"마운자로\",\"doseMg\":2.5}",
        "{\"injectionCount\":1,\"unknown\":null}", "{\"effectiveFrom\":\"2026-07-01T00:00:00Z\"}", "{\"effectiveFrom\":\"2026-07-01T09:00:00\"}",
        "{\"effectiveFrom\":1782864000}", "{\"effectiveFrom\":\"bad\"}", "{\"effectiveFrom\":\"2026-06-14\"}",
        "[]", "null", "\"x\"", "{",
    })
    void patch_bodies(String body) {
        patch(registered(), "rec", body);
    }

    /**
     * 의도된 차이: int 범위를 넘는 injectionCount. pydantic 은 받고 INTEGER 컬럼에 쓰다가 500 이 난다 — 처리되지 않은 오류를
     * 따라 하지 않고 Java 는 422 로 막는다. Python 이 고쳐지면(422) both(...) 비교로 바꾼다.
     */
    @Test void injection_count_beyond_int_python_500_java_422() {
        Vars v = registered();
        for (String n : new String[] {"2147483648", "99999999999999999999999"}) {
            String body = "{\"injectionCount\":" + n + "}";
            Response py = python("PATCH", PATH + "/{rec}", as("user"), body, v);
            Response jv = java("PATCH", PATH + "/{rec}", as("user"), body, v);
            assertThat(py.status()).as(n).isEqualTo(500);
            assertThat(jv.status()).as(n).isEqualTo(422);
            assertThat(jv.body().at("/error/code").asString()).isEqualTo("VALIDATION_ERROR");
        }
        sameRows(v); // 양쪽 다 아무것도 안 바뀌었다
    }

    // ── 교차: 한쪽이 쓴 이력을 다른 쪽이 같게 읽는다 ──

    @Test void written_by_java_read_by_both() {
        Vars v = user();
        // 녹화할 때는 Python 사용자에게 Java 가 쓰고 양쪽이 읽는다. 재생에는 Python 사용자의 행이 없어 Java 사용자에게 쓴다
        String writer = sides(v).get(0).get("user");
        v.put("user", writer, writer);
        Response first = java("POST", PATH, as("user"),
                "{\"drugName\":\"위고비\",\"doseMg\":1.0,\"startedAt\":\"" + daysAgo(40) + "\"}", v);
        assertThat(first.status()).isEqualTo(200);
        String written = first.body().at("/data/medicationId").asString();
        // Python 이 읽은 id 가 Java 가 쓴 행의 id 였다 — 녹화할 때의 그 id 를 함께 적어 둔다.
        // 아래 Python 쪽 단언이 실제로 무언가를 확인하는 것은 녹화할 때뿐이다 (재생에서는 녹화한 값끼리의 비교)
        JsonNode writtenWhenRecorded = Recordings.answer("Java 가 쓴 투약 기록 id", Map.of(), () -> written, () -> written);
        Exchange cur = current(v);
        assertThat(cur.python().body().at("/data/medicationId").asString())
                .isEqualTo(writtenWhenRecorded.asString());
        assertThat(cur.java().body().at("/data/medicationId").asString())
                .isEqualTo(written);
        events(v);
    }
}
