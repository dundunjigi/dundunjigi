package com.dundunjigi.be.repository;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.transaction.support.TransactionTemplate;

/** 정본 backend/app/crud/user_state.py 와 같은 정렬 · NULL 필터인지 확인한다. */
class UserStateRepositoryTest extends IntegrationTest {
    @Autowired UserRepository users;
    @Autowired UserStateRepository states;
    @Autowired TransactionTemplate tx;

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

    @Test
    void latest_breaks_recorded_at_ties_by_created_at_then_id() {
        UUID u = user();
        state(u, "80", "2026-11-01T00:00:00Z");
        state(u, "81", "2026-11-01T00:00:00Z"); // 나중 트랜잭션 → created_at 이 늦다
        Optional<UserState> latest = inTx(() -> states.latest(u));
        assertThat(latest.map(UserState::getWeightKg))
                .hasValueSatisfying(w -> assertThat(w).isEqualByComparingTo("81"));
    }

    @Test
    void latest_is_empty_without_rows() {
        UUID u = user();
        Optional<UserState> latest = inTx(() -> states.latest(u));
        assertThat(latest).isEmpty();
    }
}
