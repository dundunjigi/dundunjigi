package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.domain.meal.MealForAnalysis;
import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.domain.meal.NewModelItem;
import com.dundunjigi.be.repository.FoodRefSearchRepository;
import com.dundunjigi.be.repository.MealAnalysisRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code meal.analyze} 작업의 DB 단계. 메서드는 모두 MANDATORY — 경계(load 의 읽기 · complete 의 쓰기)는 큐가 연다.
 * 스스로 커밋하지 않으므로 실패하면 DONE 과 함께 통째로 롤백된다 (Python {@code test_worker_does_not_commit}).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class MealAnalysisService {

    private final MealAnalysisRepository meals;
    private final FoodRefSearchRepository foods;

    public MealAnalysisService(MealAnalysisRepository meals, FoodRefSearchRepository foods) {
        this.meals = meals;
        this.foods = foods;
    }

    /** 잠그지 않고 읽는다 — AI 를 부르는 내내 사용자의 삭제 요청을 막지 않는다. */
    public Optional<MealForAnalysis> find(UUID mealId) {
        return meals.find(mealId);
    }

    /** 쓰기 직전에 잠그고 다시 읽는다. */
    public Optional<MealForAnalysis> lock(UUID mealId) {
        return meals.lock(mealId);
    }

    /** {@link #replaceModelItems} 의 공급자 안에서 쓴다 — DB 오류가 바깥 트랜잭션을 rollback-only 로 찍지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DataAccessException.class)
    public Set<String> existingFoodRefIds(Set<String> ids) {
        return foods.existingIds(ids);
    }

    /** {@link #replaceModelItems} 의 공급자 안에서 쓴다 — DB 오류가 바깥 트랜잭션을 rollback-only 로 찍지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DataAccessException.class)
    public Map<String, String> foodRefNames(Set<String> ids) {
        return foods.namesByIds(ids);
    }

    /**
     * 기존 {@code source=MODEL} 항목을 지우고 새로 넣는다. SAVEPOINT 안에서 한다 — DB 가 거부하는 값이 있으면 SAVEPOINT 만
     * 되돌리고 다시 던진다. 바깥 트랜잭션은 살아 있어 호출부가 같은 트랜잭션으로 FAILED 를 쓸 수 있다
     * (Python {@code db.begin_nested()}, analyze_meal 모듈 docstring).
     *
     * <p>새 항목은 SAVEPOINT 를 건 <b>뒤에</b> {@code items} 로 만든다 — Python 은 후보 확인 · 이름 매칭({@code _link}) ·
     * 공공 DB 이름 조회도 {@code begin_nested} 안에서 한다. 그 읽기가 DB 오류를 내도 SAVEPOINT 로 aborted 상태를 풀어야
     * FAILED 를 쓸 수 있다. 공급자 안에서 부르는 {@code @Transactional} 메서드도 모두 {@code noRollbackFor} 여야 한다.
     *
     * <p>{@code noRollbackFor} 가 없으면 예외가 이 메서드를 빠져나갈 때 참여 중인 바깥 트랜잭션이 rollback-only 로 찍혀
     * FAILED 를 커밋할 수 없다.
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = DataAccessException.class)
    public void replaceModelItems(UUID mealId, Supplier<List<NewModelItem>> items) {
        // JpaTransactionManager 는 savepoint 를 지원하지 않는다(NestedTransactionNotSupportedException) — SQL 로 직접 건다.
        // JdbcTemplate 은 큐가 연 트랜잭션의 커넥션을 쓰므로 같은 트랜잭션 안의 SAVEPOINT 다.
        meals.savepoint();
        try {
            List<NewModelItem> newItems = items.get();
            meals.deleteModelItems(mealId);
            for (NewModelItem item : newItems) {
                meals.insertModelItem(mealId, item);
            }
            meals.releaseSavepoint();
        } catch (DataAccessException e) {
            meals.rollbackToSavepoint();
            throw e;
        }
    }

    public void setStatus(UUID mealId, MealStatus status) {
        meals.setStatus(mealId, status);
    }
}
