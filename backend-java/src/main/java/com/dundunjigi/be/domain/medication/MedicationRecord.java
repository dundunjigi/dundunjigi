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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * {@code medication_records} — 기간 모델(effective_from ~ effective_to, 현재 행은 effective_to NULL). Python 대응
 * backend/app/models/medication.py::MedicationRecord.
 *
 * <p><b>행 하나 = 용량 변경 1건</b>이다. 투약 1회가 아니다. 부분 UNIQUE 인덱스({@code user_id WHERE effective_to IS NULL})
 * 때문에 새 행을 열기 전에 현재 행을 닫고 flush 해야 한다. DB ENUM {@code medication_stage} 에는 REDUCED 가 있다
 * (Alembic 817327c34a0e).
 *
 * <p><b>{@code @DynamicUpdate} — 바뀐 칸만 UPDATE 한다</b> (SQLAlchemy 와 같다). Hibernate 기본은 전체 칸을 쓰는데, 그러면
 * 잠금 없이 읽어 둔 인스턴스(POST 의 현재 행 · 정정 캐스케이드가 잠그기 전에 올라온 이웃)를 고쳐 커밋할 때 그 사이 다른
 * 트랜잭션이 커밋한 정정(dose_mg · stage · effective_from …)을 옛 값으로 되돌린다 ({@code MedicationServiceTest}).
 */
@Entity
@DynamicUpdate
@Table(name = "medication_records")
public class MedicationRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** {@link DrugName#value()} 그대로 (VARCHAR). */
    @Column(name = "drug_name", nullable = false, length = 128)
    private String drugName;

    @Column(name = "dose_mg", nullable = false, precision = 6, scale = 3)
    private BigDecimal doseMg;

    /** 그 구간이 시작될 때의 회차 (전체 투약 시작일 기준). */
    @Column(name = "injection_count", nullable = false)
    private int injectionCount;

    /** 쓰기 시점의 판정 기록. 조회는 이 값을 읽지 않고 오늘 기준으로 다시 판정한다. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, columnDefinition = "medication_stage")
    private MedicationStage stage;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    /** 종료일. 현재 상태면 null. */
    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    /** DB 트리거가 아니다 — Python 도 ORM 이 UPDATE 에 now() 를 넣는다. */
    @UpdateTimestamp(source = SourceType.DB)
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected MedicationRecord() {}

    /** 새 현재 행. effective_to 는 null — 이게 곧 '현재' 다. */
    public MedicationRecord(UUID userId, DrugName drug, BigDecimal doseMg, int injectionCount, MedicationStage stage,
                            LocalDate effectiveFrom) {
        this.userId = userId;
        this.drugName = drug.value();
        this.doseMg = doseMg;
        this.injectionCount = injectionCount;
        this.stage = stage;
        this.effectiveFrom = effectiveFrom;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getDrugName() { return drugName; }
    public BigDecimal getDoseMg() { return doseMg; }
    public int getInjectionCount() { return injectionCount; }
    public MedicationStage getStage() { return stage; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }

    /**
     * 저장된 약물명을 열거형으로. 모르는 값이면 Python {@code DrugName(record.drug_name)} 처럼 실패한다(500) —
     * 지원하지 않는 약물은 API 경계에서 막혀 정상 경로로는 저장되지 않는다.
     */
    public DrugName drug() {
        return DrugName.fromValue(drugName)
                .orElseThrow(() -> new IllegalStateException("지원하지 않는 약물명이 저장돼 있다"));
    }

    public void setDrug(DrugName drug) { this.drugName = drug.value(); }
    public void setDoseMg(BigDecimal doseMg) { this.doseMg = doseMg; }
    public void setInjectionCount(int injectionCount) { this.injectionCount = injectionCount; }
    public void setStage(MedicationStage stage) { this.stage = stage; }
    public void setEffectiveFrom(LocalDate effectiveFrom) { this.effectiveFrom = effectiveFrom; }

    /** 현재 행을 닫는다. 부분 UNIQUE 인덱스를 풀려면 호출자가 곧바로 flush 해야 한다. */
    public void close(LocalDate effectiveTo) { this.effectiveTo = effectiveTo; }
}
