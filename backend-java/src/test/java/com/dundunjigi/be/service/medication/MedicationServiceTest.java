package com.dundunjigi.be.service.medication;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.UserService;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 비교 테스트가 못 보는 것 — updated_at 갱신, 조회가 쓰지 않는다는 것. */
class MedicationServiceTest extends IntegrationTest {
    @Autowired MedicationService service;
    @Autowired UserService users;
    @Autowired JdbcTemplate jdbc;

    UUID user() {
        return users.createProfile(new ProfileCreateRequest(
                "m", new BigDecimal("170"), new BigDecimal("70"), new BigDecimal("600"))).userId();
    }

    OffsetDateTime updatedAt(UUID record) {
        return jdbc.queryForObject("select updated_at from medication_records where id = ?", OffsetDateTime.class, record);
    }

    @Test
    void correction_bumps_updated_at_and_keeps_created_at() throws Exception {
        UUID user = user();
        UUID record = service.register(user, new MedicationRegisterRequest(DrugName.WEGOVY, new BigDecimal("1.0"),
                LocalDate.of(2026, 6, 14))).medicationId();
        OffsetDateTime created = jdbc.queryForObject(
                "select created_at from medication_records where id = ?", OffsetDateTime.class, record);
        OffsetDateTime before = updatedAt(record);
        Thread.sleep(20);
        service.correct(user, record, new MedicationCorrectRequest(null, new BigDecimal("0.5"), null, null));
        assertThat(updatedAt(record)).isAfter(before);
        assertThat(jdbc.queryForObject("select created_at from medication_records where id = ?", OffsetDateTime.class,
                record)).isEqualTo(created);
    }

    @Test
    void reads_do_not_write() throws Exception {
        UUID user = user();
        UUID record = service.register(user, new MedicationRegisterRequest(DrugName.WEGOVY, new BigDecimal("1.0"),
                LocalDate.of(2026, 1, 5))).medicationId();
        // 저장된 단계를 낡은 값으로 박아 둔다 — 조회는 다시 판정해 응답하지만 행은 안 고친다
        jdbc.update("update medication_records set stage = 'INITIAL' where id = ?", record);
        OffsetDateTime before = updatedAt(record);
        Thread.sleep(20);
        assertThat(service.current(user).stage().name()).isEqualTo("MAINTENANCE");
        service.doseEvents(user);
        assertThat(updatedAt(record)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select stage::text from medication_records where id = ?", String.class, record))
                .isEqualTo("INITIAL");
    }
}
