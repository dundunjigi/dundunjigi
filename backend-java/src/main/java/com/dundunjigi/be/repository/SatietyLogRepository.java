package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.SatietyLog;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface SatietyLogRepository extends Repository<SatietyLog, UUID> {

    SatietyLog save(SatietyLog entity);

    Optional<SatietyLog> findByMealId(UUID mealId);

    /** 식전 포만감과 최초 기록 시각을 보존한다. */
    @Modifying
    @Query(value = """
            insert into satiety_logs (id, meal_id, satiety_after, logged_at)
            values (:id, :mealId, :pct, :loggedAt)
            on conflict (meal_id) do update set satiety_after = excluded.satiety_after
            """, nativeQuery = true)
    void setSatietyAfter(UUID id, UUID mealId, int pct, OffsetDateTime loggedAt);
}
