package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.Meal;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** crud.mark_recalculating 의 평가 행 DELETE. 엔티티가 없는 테이블이라 네이티브다. */
public interface MealRecalculationRepository extends Repository<Meal, UUID> {

    @Modifying
    @Query(value = "delete from qqs_evaluations where meal_id = :mealId", nativeQuery = true)
    int deleteEvaluation(@Param("mealId") UUID mealId);
}
