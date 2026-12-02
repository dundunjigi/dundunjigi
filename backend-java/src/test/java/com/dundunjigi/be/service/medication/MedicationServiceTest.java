package com.dundunjigi.be.service.medication;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.domain.medication.MedicationRecord;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.UserService;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 비교 테스트가 못 보는 것 — updated_at 갱신, 조회가 쓰지 않는다는 것, 엇갈린 트랜잭션이 정정을 덮지 않는다는 것. */
class MedicationServiceTest extends IntegrationTest {
    @Autowired MedicationService service;
    @Autowired UserService users;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired MedicationRecordRepository records;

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

    /**
     * POST 는 현재 행을 잠그지 않고 읽어 닫는다. 그 사이 PATCH 가 같은 행을 정정해 커밋하면, 전체 칸을 쓰는 UPDATE 는
     * 정정한 dose_mg · stage 를 읽어 둔 옛 값으로 되돌린다. 바뀐 칸만 쓰면(@DynamicUpdate, SQLAlchemy 와 같다) 정정이 남는다.
     */
    @Test
    void stale_instance_does_not_overwrite_a_concurrent_correction() throws Exception {
        UUID user = user();
        UUID record = service.register(user, new MedicationRegisterRequest(DrugName.WEGOVY, new BigDecimal("1.7"),
                LocalDate.of(2026, 6, 14))).medicationId();
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(s -> {
                MedicationRecord stale = records.findByUserIdAndEffectiveToIsNull(user).orElseThrow(); // 잠금 없이 읽음
                try { // 다른 트랜잭션(다른 스레드)이 정정을 커밋한다
                    other.submit(() -> service.correct(user, record,
                            new MedicationCorrectRequest(null, new BigDecimal("0.5"), null, null))).get(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                stale.close(LocalDate.of(2026, 11, 30)); // POST 의 close_current
            });
        } finally {
            other.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select dose_mg from medication_records where id = ?", BigDecimal.class, record))
                .isEqualByComparingTo("0.5");
        assertThat(jdbc.queryForObject("select effective_to from medication_records where id = ?", LocalDate.class, record))
                .isEqualTo(LocalDate.of(2026, 11, 30));
    }
}
