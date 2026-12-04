package com.dundunjigi.be.domain.meal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;

/** {@code satiety_logs} — 끼니당 하나(UNIQUE meal_id). Python 대응 backend/app/models/meal.py::SatietyLog. created_at 은 없다. */
@Entity
@DynamicUpdate
@Table(name = "satiety_logs")
public class SatietyLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "meal_id", nullable = false)
    private UUID mealId;

    @Column(name = "satiety_before")
    private Integer satietyBefore;

    @Column(name = "satiety_after")
    private Integer satietyAfter;

    @Column(name = "hunger_return_minutes")
    private Integer hungerReturnMinutes;

    @Column(name = "user_comment")
    private String userComment;

    @Column(name = "logged_at", nullable = false)
    private OffsetDateTime loggedAt;

    protected SatietyLog() {}

    public SatietyLog(UUID mealId, int satietyBefore, OffsetDateTime loggedAt) {
        this.mealId = mealId;
        this.satietyBefore = satietyBefore;
        this.loggedAt = loggedAt;
    }

    public UUID getId() { return id; }
    public UUID getMealId() { return mealId; }
    public Integer getSatietyBefore() { return satietyBefore; }
    public Integer getSatietyAfter() { return satietyAfter; }
    public Integer getHungerReturnMinutes() { return hungerReturnMinutes; }
    public String getUserComment() { return userComment; }
    public OffsetDateTime getLoggedAt() { return loggedAt; }
}
