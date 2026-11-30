package com.dundunjigi.be.domain.medication;

import com.dundunjigi.be.domain.MedicationStage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code medication_records} — 기간 모델(effective_from ~ effective_to, 현재 행은 effective_to NULL).
 * M2a 는 읽기만 한다 (onboardingStatus). 쓰기 · 단계 판정은 M2c. DB ENUM 에 REDUCED 가 아직 없다.
 */
@Entity
@Table(name = "medication_records")
public class MedicationRecord {
    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(name = "drug_name", nullable = false, length = 128) private String drugName;
    @Column(name = "dose_mg", nullable = false, precision = 6, scale = 3) private BigDecimal doseMg;
    @Column(name = "injection_count", nullable = false) private int injectionCount;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, columnDefinition = "medication_stage")
    private MedicationStage stage;
    @Column(name = "effective_from", nullable = false) private LocalDate effectiveFrom;
    @Column(name = "effective_to") private LocalDate effectiveTo;
    @Column(name = "created_at", nullable = false, updatable = false) private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false) private OffsetDateTime updatedAt;

    protected MedicationRecord() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
}
