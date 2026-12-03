package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.Meal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** {@code meals} 접근. 정본 backend/app/crud/meal.py. */
public interface MealRepository extends Repository<Meal, UUID> {

    String OWNED = "select * from meals where id = :mealId and user_id = :userId and deleted_at is null";

    Meal save(Meal meal);

    /** crud.get_owned_meal — 소유권 누출을 막는 유일한 WHERE. 복사하지 말고 이걸 부른다. */
    @Query(value = OWNED, nativeQuery = true)
    Optional<Meal> findOwned(@Param("userId") UUID userId, @Param("mealId") UUID mealId);

    @Query(value = OWNED + " for update", nativeQuery = true)
    Optional<Meal> findOwnedForUpdate(@Param("userId") UUID userId, @Param("mealId") UUID mealId);

    @Modifying
    @Query("""
            update Meal m set m.deletedAt = :deletedAt
            where m.id = :mealId and m.userId = :userId and m.deletedAt is null
            """)
    int softDeleteOwned(@Param("userId") UUID userId, @Param("mealId") UUID mealId,
                        @Param("deletedAt") OffsetDateTime deletedAt);
}
