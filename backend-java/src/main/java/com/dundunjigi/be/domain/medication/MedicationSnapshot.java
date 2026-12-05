package com.dundunjigi.be.domain.medication;

import com.dundunjigi.be.domain.MedicationStage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * {@code medication_snapshots} — 식사 당시 투약 정보를 값으로 복사해 둔 것. 생성 후 바꾸지 않는다(updated_at 없음).
 * Python 대응 backend/app/models/medication.py::MedicationSnapshot. 약제 · 용량은 로그에 남기지 않는다.
 */
@Entity
@Table(name = "medication_snapshots")
public class MedicationSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "source_record_id")
    private UUID sourceRecordId;

    @Column(name = "drug_name", length = 128)
    private String drugName;

    @Column(name = "dose_mg", precision = 6, scale = 3)
    private BigDecimal doseMg;

    @Column(name = "injection_count")
    private Integer injectionCount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, columnDefinition = "medication_stage")
    private MedicationStage stage;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected MedicationSnapshot() {}

    /** crud.medication.add_snapshot — 값을 복사한다 (단계는 다시 판정하지 않는다). 없으면 PRE_DOSE 빈 스냅샷. */
    public static MedicationSnapshot of(UUID userId, MedicationRecord source) {
        MedicationSnapshot s = new MedicationSnapshot();
        s.userId = userId;
        if (source == null) {
            s.stage = MedicationStage.PRE_DOSE;
        } else {
            s.sourceRecordId = source.getId();
            s.drugName = source.getDrugName();
            s.doseMg = source.getDoseMg();
            s.injectionCount = source.getInjectionCount();
            s.stage = source.getStage();
        }
        return s;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getSourceRecordId() { return sourceRecordId; }
    public String getDrugName() { return drugName; }
    public BigDecimal getDoseMg() { return doseMg; }
    public Integer getInjectionCount() { return injectionCount; }
    public MedicationStage getStage() { return stage; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
