package com.dundunjigi.be.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.repository.UserRepository;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 비교 테스트가 못 보는 것 — updated_at 갱신과 트랜잭션 원자성. */
class UserServiceTest extends IntegrationTest {
    @Autowired UserService service;
    @Autowired UserRepository users;
    @Autowired TransactionTemplate tx;

    @Test
    void patch_bumps_updated_at_in_a_new_transaction() throws Exception {
        UUID id = service.createProfile(new ProfileCreateRequest(
                "u", new BigDecimal("170"), new BigDecimal("70"), new BigDecimal("600"))).userId();
        OffsetDateTime before = tx.execute(s -> users.findById(id).orElseThrow().getUpdatedAt());
        Thread.sleep(20);
        service.updateMe(id, new ProfileUpdateRequest("v", null, null, null));
        OffsetDateTime after = tx.execute(s -> users.findById(id).orElseThrow().getUpdatedAt());
        assertThat(after).isAfter(before);
    }

    @Test
    void create_profile_rolls_back_user_when_state_insert_fails() {
        // weightKg 9999.99 는 Numeric(5,2) 를 넘는다 → DB 오류 → users 행도 남지 않아야 한다 (한 트랜잭션)
        long usersBefore = users.count();
        assertThatThrownBy(() -> service.createProfile(new ProfileCreateRequest(
                "x", new BigDecimal("170"), new BigDecimal("9999.99"), new BigDecimal("600"))))
                .isInstanceOf(RuntimeException.class);
        assertThat(users.count()).isEqualTo(usersBefore);
    }
}
