package com.dundunjigi.be.domain.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/** {@code user_states}. 체중의 유일한 출처. Python 대응 backend/app/models/user.py::UserState. */
@Entity
@Table(name = "user_states")
public class UserState {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "appetite_level")
    private Integer appetiteLevel;

    @Column(name = "weight_kg", precision = 5, scale = 2)
    private BigDecimal weightKg;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "gi_symptoms", nullable = false, columnDefinition = "jsonb")
    private List<GiSymptom> giSymptoms = new ArrayList<>();

    @Column(columnDefinition = "text")
    private String note;

    @Column(name = "recorded_at", nullable = false)
    private OffsetDateTime recordedAt;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected UserState() {}

    public UserState(UUID userId, BigDecimal weightKg, OffsetDateTime recordedAt,
                     Integer appetiteLevel, List<GiSymptom> giSymptoms, String note) {
        this.userId = userId;
        this.weightKg = weightKg;
        this.recordedAt = recordedAt;
        this.appetiteLevel = appetiteLevel;
        this.giSymptoms = new ArrayList<>(giSymptoms);
        this.note = note;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public Integer getAppetiteLevel() { return appetiteLevel; }
    public BigDecimal getWeightKg() { return weightKg; }
    public List<GiSymptom> getGiSymptoms() { return List.copyOf(giSymptoms); }
    public String getNote() { return note; }
    public OffsetDateTime getRecordedAt() { return recordedAt; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
