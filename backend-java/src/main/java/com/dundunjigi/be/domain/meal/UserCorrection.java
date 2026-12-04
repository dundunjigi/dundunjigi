package com.dundunjigi.be.domain.meal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * {@code user_corrections} — AI 인식값을 사용자가 고친 변경 전/후. Python 대응 backend/app/models/meal.py::UserCorrection.
 * 값이 null 인 키도 남긴다 (Python 은 {@code {"confidence": null}} 을 그대로 저장한다) — 호출자는 {@code LinkedHashMap} 을 쓴다.
 */
@Entity
@Table(name = "user_corrections")
public class UserCorrection {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "meal_item_id", nullable = false)
    private UUID mealItemId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "original_value", nullable = false, columnDefinition = "jsonb")
    private Map<String, String> originalValue;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "corrected_value", nullable = false, columnDefinition = "jsonb")
    private Map<String, String> correctedValue;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "corrected_at", nullable = false, updatable = false)
    private OffsetDateTime correctedAt;

    protected UserCorrection() {}

    public UserCorrection(UUID mealItemId, Map<String, String> originalValue, Map<String, String> correctedValue) {
        this.mealItemId = mealItemId;
        this.originalValue = originalValue;
        this.correctedValue = correctedValue;
    }

    public UUID getId() { return id; }
    public UUID getMealItemId() { return mealItemId; }
    public Map<String, String> getOriginalValue() { return originalValue; }
    public Map<String, String> getCorrectedValue() { return correctedValue; }
    public OffsetDateTime getCorrectedAt() { return correctedAt; }
}
