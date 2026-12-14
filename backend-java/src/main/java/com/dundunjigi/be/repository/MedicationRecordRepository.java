package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.medication.MedicationRecord;
import com.dundunjigi.be.domain.medication.PastDose;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code medication_records} 접근. 정본 backend/app/crud/medication.py — ORDER BY 와 동점 처리(created_at)까지 같게 둔다.
 *
 * <p>현재 행 = effective_to IS NULL (부분 UNIQUE 로 사용자당 하나). 잠그는 조회(get_owned · lock_from)는 SQLAlchemy
 * {@code with_for_update()} 와 같은 {@code FOR UPDATE} 를 쓰려고 네이티브 SQL 이다 — Hibernate 의 PESSIMISTIC_WRITE 는
 * PostgreSQL 에서 다른 잠금 강도로 나갈 수 있다.
 */
public interface MedicationRecordRepository extends Repository<MedicationRecord, UUID> {

    /** 온보딩 상태(UserService)가 쓴다. */
    boolean existsByUserIdAndEffectiveToIsNull(UUID userId);

    MedicationRecord save(MedicationRecord record);

    /** crud.get_current — 진행 중인 투약 기록. */
    Optional<MedicationRecord> findByUserIdAndEffectiveToIsNull(UUID userId);

    /** crud.get_dosing_start_date — 전체 투약 시작일 = 가장 오래된 행의 effective_from. 기록이 없으면 null. */
    @Query("select min(r.effectiveFrom) from MedicationRecord r where r.userId = :userId")
    LocalDate findDosingStartDate(@Param("userId") UUID userId);

    /** crud.get_first — 가장 오래된 행. */
    Optional<MedicationRecord> findFirstByUserIdOrderByEffectiveFromAscCreatedAtAsc(UUID userId);

    /** crud.get_owned — 그 사용자의 행만, 잠가서. 남의 id 면 빈 값이다. */
    @Query(value = "select * from medication_records where id = :id and user_id = :userId for update",
            nativeQuery = true)
    Optional<MedicationRecord> findOwnedForUpdate(@Param("userId") UUID userId, @Param("id") UUID id);

    /** crud.get_previous — 바로 앞 구간. */
    Optional<MedicationRecord> findFirstByUserIdAndEffectiveFromLessThanOrderByEffectiveFromDesc(
            UUID userId, LocalDate effectiveFrom);

    /** crud.get_next — 바로 뒤 구간. */
    Optional<MedicationRecord> findFirstByUserIdAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
            UUID userId, LocalDate effectiveFrom);

    /** crud.lock_from — 그 날짜 이후 구간을 전부 잠근다. 오름차순으로 잠가 잠금 순서를 단조롭게 둔다. */
    @Query(value = "select * from medication_records where user_id = :userId and effective_from >= :from"
            + " order by effective_from asc for update", nativeQuery = true)
    List<MedicationRecord> lockFrom(@Param("userId") UUID userId, @Param("from") LocalDate from);

    /** crud.list_doses_desc(exclude_id=None, before=None) — (약물, 용량), 최신이 먼저. 약물로 거르지 않는다. */
    @Query("select new com.dundunjigi.be.domain.medication.PastDose(r.drugName, r.doseMg) from MedicationRecord r"
            + " where r.userId = :userId order by r.effectiveFrom desc, r.createdAt desc")
    List<PastDose> listDosesDesc(@Param("userId") UUID userId);

    /** crud.list_doses_desc(exclude_id, before) — 그 행 자신을 빼고, 그 날짜보다 앞선 구간만. */
    @Query("select new com.dundunjigi.be.domain.medication.PastDose(r.drugName, r.doseMg) from MedicationRecord r"
            + " where r.userId = :userId and r.id <> :excludeId and r.effectiveFrom < :before"
            + " order by r.effectiveFrom desc, r.createdAt desc")
    List<PastDose> listDosesDescBefore(@Param("userId") UUID userId, @Param("excludeId") UUID excludeId,
                                       @Param("before") LocalDate before);

    /** crud.list_history — 이력 전체, 오래된 순. */
    List<MedicationRecord> findByUserIdOrderByEffectiveFromAscCreatedAtAsc(UUID userId);
}
