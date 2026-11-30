package com.dundunjigi.be.domain.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/** {@code users}. 정본은 backend/app/models/user.py — 스키마를 바꾸면 Alembic 과 함께 여기도 맞춘다. */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "auth_provider", length = 32)
    private String authProvider;

    /** 카카오는 이메일이 선택 동의라 계정 식별은 이 값으로 한다. */
    @Column(name = "provider_user_id", length = 128)
    private String providerUserId;

    @Column(length = 255)
    private String email;

    @Column(nullable = false, length = 64)
    private String nickname;

    @Column(name = "height_cm", precision = 4, scale = 1)
    private BigDecimal heightCm;

    /** 알레르기 · 못 먹는 음식 (JSONB). 모양은 M2 에서 타입으로 굳힌다 — 지금은 JSON 문자열 그대로. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String restrictions = "[]";

    @Column(name = "fcm_token", length = 255)
    private String fcmToken;

    @Column(name = "fcm_token_updated_at")
    private OffsetDateTime fcmTokenUpdatedAt;

    @Column(name = "notification_enabled", nullable = false)
    private boolean notificationEnabled = true;

    /** 평소 한 끼 열량(kcal). Quantity 감소폭의 분모 (D7). */
    @Column(name = "baseline_meal_kcal", nullable = false, precision = 7, scale = 2)
    private BigDecimal baselineMealKcal;

    @CreationTimestamp(source = SourceType.DB)
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    /** DB 트리거가 아니다 — Python 도 ORM 이 UPDATE 에 now() 를 넣는다. */
    @UpdateTimestamp(source = SourceType.DB)
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected User() {}

    public User(String nickname, BigDecimal baselineMealKcal) {
        this.nickname = nickname;
        this.baselineMealKcal = baselineMealKcal;
    }

    public User(String nickname, BigDecimal heightCm, BigDecimal baselineMealKcal) {
        this.nickname = nickname;
        this.heightCm = heightCm;
        this.baselineMealKcal = baselineMealKcal;
    }

    public UUID getId() { return id; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public void setHeightCm(BigDecimal heightCm) { this.heightCm = heightCm; }
    public void setBaselineMealKcal(BigDecimal baselineMealKcal) { this.baselineMealKcal = baselineMealKcal; }
    public String getNickname() { return nickname; }
    public BigDecimal getBaselineMealKcal() { return baselineMealKcal; }
    public BigDecimal getHeightCm() { return heightCm; }
    public String getRestrictions() { return restrictions; }
    public void setRestrictions(String restrictionsJson) { this.restrictions = restrictionsJson; }
    public boolean isNotificationEnabled() { return notificationEnabled; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
}
