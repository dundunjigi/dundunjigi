package com.dundunjigi.be.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.user.GiSeverity;
import com.dundunjigi.be.domain.user.GiSymptom;
import com.dundunjigi.be.domain.user.GiSymptomCode;
import com.dundunjigi.be.domain.user.User;
import com.dundunjigi.be.domain.user.UserState;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 정본 backend/app/crud/user_state.py 와 같은 정렬 · NULL 필터인지 확인한다. */
class UserStateRepositoryTest extends IntegrationTest {
    @Autowired UserRepository users;
    @Autowired UserStateRepository states;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;

    private UUID user() { return tx.execute(s -> users.save(new User("r", new BigDecimal("600"))).getId()); }
    private void state(UUID u, String w, String at) {
        tx.executeWithoutResult(s -> states.save(new UserState(u, w == null ? null : new BigDecimal(w),
                OffsetDateTime.parse(at), null, List.of(), null)));
    }

    // tx.execute 를 assertThat 에 바로 넣으면 오버로드 추론이 모호해서 타입을 고정한다.
    private <T> T inTx(java.util.function.Supplier<T> body) { return tx.execute(s -> body.get()); }

    @Test
    void latest_weight_skips_rows_without_weight() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        state(u, null, "2026-11-02T00:00:00Z");
        Optional<BigDecimal> w = inTx(() -> states.latestWeight(u));
        assertThat(w).contains(new BigDecimal("80.00"));
    }

    @Test
    void latest_weight_before_is_strictly_before() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        state(u, "79", "2026-11-02T00:00:00Z");
        Optional<BigDecimal> before = inTx(() -> states.latestWeightBefore(u, OffsetDateTime.parse("2026-11-02T00:00:00Z")));
        assertThat(before)
                .hasValueSatisfying(w -> assertThat(w).isEqualByComparingTo("80"));
    }

    /**
     * created_at 을 직접 지정한다. id 는 무작위 UUID 라 "나중에 넣은 행" 이 id 로도 이긴다는 보장이 없어서,
     * created_at 정렬을 빼면 반드시 깨지도록 id 가 큰 행에 일부러 이른 created_at 을 준다.
     */
    private void setCreatedAt(UUID u, String biggerIdAt, String smallerIdAt) {
        jdbc.update("update user_states set created_at = ?::timestamptz where id = "
                + "(select id from user_states where user_id = ? order by id desc limit 1)", biggerIdAt, u);
        jdbc.update("update user_states set created_at = ?::timestamptz where id = "
                + "(select id from user_states where user_id = ? order by id asc limit 1)", smallerIdAt, u);
    }

    private BigDecimal weightOfRow(UUID u, String order) {
        return jdbc.queryForObject("select weight_kg from user_states where user_id = ? order by id " + order
                + " limit 1", BigDecimal.class, u);
    }

    @Test
    void latest_breaks_recorded_at_ties_by_created_at_then_id() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        state(u, "81", "2026-11-01T00:00:00Z");
        setCreatedAt(u, "2026-11-01T00:00:00Z", "2026-11-02T00:00:00Z"); // 큰 id = 이른 created_at
        Optional<UserState> latest = inTx(() -> states.latest(u));
        assertThat(latest.map(UserState::getWeightKg))
                .hasValueSatisfying(w -> assertThat(w).isEqualByComparingTo(weightOfRow(u, "asc")));
    }

    @Test
    void latest_breaks_full_ties_by_larger_id() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        state(u, "81", "2026-11-01T00:00:00Z");
        setCreatedAt(u, "2026-11-01T00:00:00Z", "2026-11-01T00:00:00Z");
        Optional<UserState> latest = inTx(() -> states.latest(u));
        assertThat(latest.map(UserState::getWeightKg))
                .hasValueSatisfying(w -> assertThat(w).isEqualByComparingTo(weightOfRow(u, "desc")));
    }

    @Test
    void latest_is_empty_without_rows() {
        UUID u = user();
        Optional<UserState> latest = inTx(() -> states.latest(u));
        assertThat(latest).isEmpty();
    }

    /**
     * 두 BE 가 같은 행을 쓰는 동안 Python 이 gi_symptoms 원소에 키를 더해도 Java 가 그 행을 읽어야 한다.
     * Hibernate 는 Spring 의 JsonMapper 가 아니라 자기 Jackson3JsonFormatMapper 를 쓰고, 그 기본값은 모르는 키를
     * 거부했다(UnrecognizedPropertyException → 조회 500). JpaJsonConfig 가 모르는 키를 버리는 매퍼로 고정한다.
     * 대소문자가 다른 값("mild")은 넣지 않는다 — Python 은 enum 값(대문자)만 쓴다.
     */
    @Test
    void reads_gi_symptoms_with_keys_it_does_not_know() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        jdbc.update("update user_states set gi_symptoms = ?::jsonb where user_id = ?",
                "[{\"code\":\"NAUSEA\",\"severity\":\"MILD\",\"extra\":1}]", u);
        Optional<List<GiSymptom>> symptoms = inTx(() -> states.latest(u).map(UserState::getGiSymptoms));
        assertThat(symptoms).contains(List.of(new GiSymptom(GiSymptomCode.NAUSEA, GiSeverity.MILD)));
    }
}
