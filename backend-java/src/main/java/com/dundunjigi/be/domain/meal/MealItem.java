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
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code meal_items} — 한 끼에서 인식된 음식 1건. Python 대응 backend/app/models/meal.py::MealItem.
 *
 * <p>estimated_* 와 raw_ai_result 는 AI 워커가 SQL 로 쓴다 — Java 는 읽기만 한다 ({@code insertable/updatable = false}).
 * {@code user_corrections} 는 FK ON DELETE CASCADE 로 함께 지워진다.
 */
@Entity
@DynamicUpdate
@Table(name = "meal_items")
public class MealItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "meal_id", nullable = false)
    private UUID mealId;

    @Column(name = "food_ref_id", length = 64)
    private String foodRefId;

    @Column(name = "original_food_name", nullable = false)
    private String originalFoodName;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "estimated_amount", precision = 8, scale = 2, insertable = false, updatable = false)
    private BigDecimal estimatedAmount;

    @Column(name = "estimated_unit", length = 32, insertable = false, updatable = false)
    private String estimatedUnit;

    @Column(name = "estimated_amount_g", precision = 8, scale = 2, insertable = false, updatable = false)
    private BigDecimal estimatedAmountG;

    @Column(name = "confirmed_amount", precision = 8, scale = 2)
    private BigDecimal confirmedAmount;

    @Column(name = "confirmed_unit", length = 32)
    private String confirmedUnit;

    @Column(name = "confirmed_amount_g", precision = 8, scale = 2)
    private BigDecimal confirmedAmountG;

    @Column(precision = 4, scale = 3)
    private BigDecimal confidence;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, columnDefinition = "meal_item_source")
    private MealItemSource source;

    /** AI 응답 원본 — 읽기 전용. 여기서 양을 읽지 않는다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_ai_result", columnDefinition = "jsonb", insertable = false, updatable = false)
    private Map<String, Object> rawAiResult;

    @Column(name = "manual_kcal", precision = 10, scale = 3)
    private BigDecimal manualKcal;

    @Column(name = "manual_protein_g", precision = 10, scale = 3)
    private BigDecimal manualProteinG;

    @Column(name = "manual_fat_g", precision = 10, scale = 3)
    private BigDecimal manualFatG;

    @Column(name = "manual_carb_g", precision = 10, scale = 3)
    private BigDecimal manualCarbG;

    @Column(name = "manual_fiber_g", precision = 10, scale = 3)
    private BigDecimal manualFiberG;

    @Column(name = "manual_sodium_mg", precision = 10, scale = 3)
    private BigDecimal manualSodiumMg;

    protected MealItem() {}

    /** 사용자가 직접 추가한 음식. AI 가 추정한 적이 없어 estimated_* · raw_ai_result 는 비어 있다. */
    public static MealItem user(UUID mealId, String displayName, BigDecimal amount, String unit,
                                BigDecimal amountG, String foodRefId) {
        MealItem i = new MealItem();
        i.mealId = mealId;
        i.source = MealItemSource.USER;
        i.originalFoodName = displayName;
        i.displayName = displayName;
        i.confirmedAmount = amount;
        i.confirmedUnit = unit;
        i.confirmedAmountG = amountG;
        i.foodRefId = foodRefId;
        return i;
    }

    /** 사용자가 이름 · 양 · 매칭을 고친 결과를 덮는다. */
    public void applyUserEdit(String displayName, BigDecimal amount, String unit, BigDecimal amountG,
                              String foodRefId, BigDecimal confidence) {
        this.displayName = displayName;
        this.confirmedAmount = amount;
        this.confirmedUnit = unit;
        this.confirmedAmountG = amountG;
        this.foodRefId = foodRefId;
        this.confidence = confidence;
    }

    /** 직접 입력한 영양성분 여섯 칸을 비운다 — 이름 · 양이 바뀌면 거짓이 된다. */
    public void clearManual() {
        manualKcal = manualProteinG = manualFatG = manualCarbG = manualFiberG = manualSodiumMg = null;
    }

    public void setManual(BigDecimal kcal, BigDecimal proteinG, BigDecimal fatG, BigDecimal carbG,
                          BigDecimal fiberG, BigDecimal sodiumMg) {
        this.manualKcal = kcal;
        this.manualProteinG = proteinG;
        this.manualFatG = fatG;
        this.manualCarbG = carbG;
        this.manualFiberG = fiberG;
        this.manualSodiumMg = sodiumMg;
    }

    public void setFoodRefId(String foodRefId) { this.foodRefId = foodRefId; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public UUID getId() { return id; }
    public UUID getMealId() { return mealId; }
    public String getFoodRefId() { return foodRefId; }
    public String getOriginalFoodName() { return originalFoodName; }
    public String getDisplayName() { return displayName; }
    public BigDecimal getEstimatedAmount() { return estimatedAmount; }
    public String getEstimatedUnit() { return estimatedUnit; }
    public BigDecimal getEstimatedAmountG() { return estimatedAmountG; }
    public BigDecimal getConfirmedAmount() { return confirmedAmount; }
    public String getConfirmedUnit() { return confirmedUnit; }
    public BigDecimal getConfirmedAmountG() { return confirmedAmountG; }
    public BigDecimal getConfidence() { return confidence; }
    public MealItemSource getSource() { return source; }
    public Map<String, Object> getRawAiResult() { return rawAiResult; }
    public BigDecimal getManualKcal() { return manualKcal; }
    public BigDecimal getManualProteinG() { return manualProteinG; }
    public BigDecimal getManualFatG() { return manualFatG; }
    public BigDecimal getManualCarbG() { return manualCarbG; }
    public BigDecimal getManualFiberG() { return manualFiberG; }
    public BigDecimal getManualSodiumMg() { return manualSodiumMg; }
}
