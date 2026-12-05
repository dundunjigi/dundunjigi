package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.MealItem;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** {@code meal_items} 접근. 정본 backend/app/crud/meal.py. */
public interface MealItemRepository extends Repository<MealItem, UUID> {

    MealItem save(MealItem item);

    List<MealItem> findByMealIdAndIdIn(UUID mealId, Collection<UUID> ids);

    Optional<MealItem> findByMealIdAndId(UUID mealId, UUID id);

    List<MealItem> findByMealId(UUID mealId);

    /**
     * crud.delete_item. 벌크 DELETE 라 이미 지워진 행이면 0 을 돌려줄 뿐 예외가 없다 — Python 에서 같은 항목 동시 DELETE 가
     * 둘 다 200 인 것과 같다 (em.remove 는 0 행이면 StaleState 계열 예외). user_corrections 는 FK CASCADE 로 함께 지워진다.
     * clearAutomatically 를 쓰지 않는다 — 같은 트랜잭션에서 고친 Meal 이 영속성 컨텍스트에서 떨어져 UPDATE 가 사라진다.
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from MealItem i where i.mealId = :mealId and i.id = :id")
    int deleteInMeal(@Param("mealId") UUID mealId, @Param("id") UUID id);
}
