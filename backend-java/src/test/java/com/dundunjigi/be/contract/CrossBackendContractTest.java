package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.contract.Exchange.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 공존 기간에는 두 BE 가 한 DB 를 쓴다 — 한쪽이 쓴 행을 양쪽이 같게 읽어야 한다.
 * 비교기는 UUID · 시각을 형식만 보므로, 같은 행을 읽는 이 시나리오에서는 id · recordedAt 이 같은 값인지 따로 단언한다.
 */
class CrossBackendContractTest extends ContractTest {

    @Autowired
    JdbcTemplate jdbc;

    static final Map<String, String> CT = Map.of("Content-Type", "application/json");
    static final Map<String, String> AS_USER = Map.of("X-User-Id", "{user}");
    static final Map<String, String> AS_USER_JSON = Map.of("Content-Type", "application/json", "X-User-Id", "{user}");

    /** 두 응답의 같은 위치 값이 문자열로 똑같은지 — 형식만 보는 비교기가 놓치는 부분. */
    private static void assertSame(Exchange e, String pointer) {
        String py = e.python().body().at(pointer).asString();
        String jv = e.java().body().at(pointer).asString();
        assertThat(py).as(pointer).isNotEmpty().isEqualTo(jv);
    }

    /**
     * 프로필 생성이 지금 시각의 첫 기록을 함께 만든다 — 고정 과거 시각으로 올린 기록이 latest 가 되려면
     * 그 첫 기록이 더 과거여야 한다. 시계에 기대지 않으려고 첫 기록을 SQL 로 10년 뒤로 미룬다.
     */
    private void pushProfileStateBack(String userId) {
        jdbc.update("update user_states set recorded_at = recorded_at - interval '10 years' where user_id = ?::uuid",
                userId);
    }

    /** Python 으로 만든 사용자를 Java 로 읽은 결과 = Python 으로 읽은 결과. */
    @Test
    void written_by_python_read_by_both() {
        Vars v = new Vars();
        Response created = python("POST", "/api/v1/users/profile", CT,
                "{\"nickname\":\"x\",\"heightCm\":170,\"weightKg\":70,\"baselineIntake\":600}", v);
        assertThat(created.status()).isEqualTo(201);
        String id = created.body().at("/data/userId").asString();
        v.put("user", id, id); // 같은 사용자를 양쪽이 읽는다
        pushProfileStateBack(id);
        Response state = python("POST", "/api/v1/user-states", AS_USER_JSON,
                "{\"weightKg\":69.5,\"giSymptoms\":[{\"code\":\"BLOATING\",\"severity\":\"SEVERE\"}],"
                        + "\"recordedAt\":\"2026-11-20T09:00:00+09:00\"}", v);
        assertThat(state.status()).isEqualTo(201);
        Exchange me = both("GET", "/api/v1/users/me", AS_USER, null, v);
        Exchange latest = both("GET", "/api/v1/user-states/latest", AS_USER, null, v);
        assertSame(me, "/data/userId");
        assertThat(me.java().body().at("/data/userId").asString()).isEqualTo(id);
        assertSame(latest, "/data/userStateId");
        assertSame(latest, "/data/recordedAt");
        assertThat(latest.java().body().at("/data/userStateId").asString())
                .isEqualTo(state.body().at("/data/userStateId").asString());
    }

    /** Java 로 쓴 것을 Python 이 같게 읽는다 — JSONB 모양 · 반올림 · 시각 저장이 같다는 증거. */
    @Test
    void written_by_java_read_by_both() {
        Vars v = new Vars();
        Response created = java("POST", "/api/v1/users/profile", CT,
                "{\"nickname\":\"y\",\"heightCm\":170,\"weightKg\":70.005,\"baselineIntake\":600.555}", v);
        assertThat(created.status()).isEqualTo(201);
        String id = created.body().at("/data/userId").asString();
        v.put("user", id, id);
        pushProfileStateBack(id);
        Response state = java("POST", "/api/v1/user-states", AS_USER_JSON,
                "{\"weightKg\":69.5,\"appetiteLevel\":2,\"giSymptoms\":[{\"code\":\"NAUSEA\",\"severity\":\"MILD\"}],"
                        + "\"note\":\"n\",\"recordedAt\":\"2026-11-20T09:00:00.5+09:00\"}", v);
        assertThat(state.status()).isEqualTo(201);
        Exchange me = both("GET", "/api/v1/users/me", AS_USER, null, v);
        Exchange latest = both("GET", "/api/v1/user-states/latest", AS_USER, null, v);
        assertSame(me, "/data/userId");
        assertThat(me.python().body().at("/data/userId").asString()).isEqualTo(id);
        assertSame(latest, "/data/userStateId");
        assertSame(latest, "/data/recordedAt");
        assertThat(latest.python().body().at("/data/userStateId").asString())
                .isEqualTo(state.body().at("/data/userStateId").asString());
    }

    /** 프로필 없이 users 행만 있는 사용자 (카카오 콜백 이후 모양) — 기록 없음 200 + null, PROFILE_REQUIRED. */
    @Test
    void user_row_without_states() {
        UUID id = jdbc.queryForObject(
                "insert into users (id, nickname, baseline_meal_kcal) values (gen_random_uuid(), 'z', 600) returning id",
                UUID.class);
        Vars v = new Vars();
        v.put("user", id.toString(), id.toString());
        Exchange latest = both("GET", "/api/v1/user-states/latest", AS_USER, null, v);
        Exchange me = both("GET", "/api/v1/users/me", AS_USER, null, v);
        assertThat(latest.python().status()).isEqualTo(200);
        assertThat(latest.python().body().at("/data").isNull()).isTrue();
        assertThat(latest.java().body().at("/data").isNull()).isTrue();
        assertThat(me.python().body().at("/data/onboardingStatus").asString()).isEqualTo("PROFILE_REQUIRED");
        assertThat(me.java().body().at("/data/onboardingStatus").asString()).isEqualTo("PROFILE_REQUIRED");
    }

    /** 현재 투약 행이 있으면 READY. */
    @Test
    void user_with_current_medication_is_ready() {
        Vars v = new Vars();
        String id = python("POST", "/api/v1/users/profile", CT,
                "{\"nickname\":\"m\",\"heightCm\":170,\"weightKg\":70,\"baselineIntake\":600}", v)
                .body().at("/data/userId").asString();
        jdbc.update("insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage, effective_from) "
                + "values (gen_random_uuid(), ?::uuid, 'WEGOVY', 0.25, 1, 'INITIAL', current_date)", id);
        v.put("user", id, id);
        Exchange me = both("GET", "/api/v1/users/me", AS_USER, null, v);
        assertSame(me, "/data/userId");
        assertThat(me.python().body().at("/data/onboardingStatus").asString()).isEqualTo("READY");
        assertThat(me.java().body().at("/data/onboardingStatus").asString()).isEqualTo("READY");
    }
}
