package com.dundunjigi.be.domain.meal;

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
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * {@code meals} — 한 끼. Python 대응 backend/app/models/meal.py::Meal. {@code updated_at} 은 없다.
 *
 * <p>{@code @DynamicUpdate}: 바뀐 칸만 UPDATE 한다. 분석 워커가 SQL 로 쓰는 칸(status · total_*)을 잠금 없이 읽어 둔
 * 인스턴스가 커밋하면서 옛 값으로 덮지 않게 한다 (SQLAlchemy 와 같다).
 */
@Entity
@DynamicUpdate
@Table(name = "meals")
public class Meal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "medication_snapshot_id", nullable = false)
    private UUID medicationSnapshotId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "meal_type", nullable = false, columnDefinition = "meal_type")
    private MealType mealType;

    /** 오브젝트 키 — 로그에 남기지 않는다. */
    @Column(name = "image_key")
    private String imageKey;

    @Column(name = "raw_text")
    private String rawText;

    @Column(name = "eaten_at", nullable = false)
    private OffsetDateTime eatenAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, columnDefinition = "meal_status")
    private MealStatus status;

    @Column(name = "is_recalculation", nullable = false)
    private boolean isRecalculation;

    @Column(nullable = false)
    private boolean skipped;

    @Column(name = "total_kcal", precision = 12, scale = 3)
    private BigDecimal totalKcal;

    @Column(name = "total_protein_g", precision = 12, scale = 3)
    private BigDecimal totalProteinG;

    @Column(name = "total_fat_g", precision = 12, scale = 3)
    private BigDecimal totalFatG;

    @Column(name = "total_carb_g", precision = 12, scale = 3)
    private BigDecimal totalCarbG;

    @Column(name = "total_fiber_g", precision = 12, scale = 3)
    private BigDecimal totalFiberG;

    @Column(name = "total_sodium_mg", precision = 12, scale = 3)
    private BigDecimal totalSodiumMg;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Meal() {}

    public Meal(UUID userId, UUID medicationSnapshotId, MealType mealType, OffsetDateTime eatenAt,
                String imageKey, String rawText, boolean skipped) {
        this.userId = userId;
        this.medicationSnapshotId = medicationSnapshotId;
        this.mealType = mealType;
        this.eatenAt = eatenAt;
        this.imageKey = imageKey;
        this.rawText = rawText;
        this.skipped = skipped;
        this.status = MealStatus.ANALYZING; // DB 기본값과 같다
    }

    /** crud.mark_recalculating 의 meals 부분. 평가 행 DELETE 는 MealRecalculationRepository 가 한다. */
    public void markRecalculating() {
        status = MealStatus.ANALYZING;
        isRecalculation = true;
        totalKcal = totalProteinG = totalFatG = totalCarbG = totalFiberG = totalSodiumMg = null;
    }

    public void setStatus(MealStatus status) { this.status = status; }

    public void confirm(BigDecimal kcal, BigDecimal proteinG, BigDecimal fatG, BigDecimal carbG, BigDecimal fiberG,
                        BigDecimal sodiumMg) {
        totalKcal = kcal;
        totalProteinG = proteinG;
        totalFatG = fatG;
        totalCarbG = carbG;
        totalFiberG = fiberG;
        totalSodiumMg = sodiumMg;
        status = MealStatus.EVALUATED;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getMedicationSnapshotId() { return medicationSnapshotId; }
    public MealType getMealType() { return mealType; }
    public String getImageKey() { return imageKey; }
    public String getRawText() { return rawText; }
    public OffsetDateTime getEatenAt() { return eatenAt; }
    public MealStatus getStatus() { return status; }
    public boolean isRecalculation() { return isRecalculation; }
    public boolean isSkipped() { return skipped; }
    public BigDecimal getTotalKcal() { return totalKcal; }
    public BigDecimal getTotalProteinG() { return totalProteinG; }
    public BigDecimal getTotalFatG() { return totalFatG; }
    public BigDecimal getTotalCarbG() { return totalCarbG; }
    public BigDecimal getTotalFiberG() { return totalFiberG; }
    public BigDecimal getTotalSodiumMg() { return totalSodiumMg; }
    public OffsetDateTime getDeletedAt() { return deletedAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
