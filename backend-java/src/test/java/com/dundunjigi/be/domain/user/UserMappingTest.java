package com.dundunjigi.be.domain.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.GoalStatus;
import com.dundunjigi.be.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** 컨텍스트가 뜬다 = ddl-auto=validate 가 Alembic 스키마와 맞다는 뜻이다. 그 위에서 읽고 쓰기까지 본다. */
@Transactional // 테스트마다 롤백한다
class UserMappingTest extends IntegrationTest {

    @Autowired
    EntityManager em;

    @Test
    void user_round_trips_with_server_defaults() {
        User user = new User("든든이", new BigDecimal("650.00"));
        em.persist(user);
        em.flush();
        em.clear();

        User loaded = em.find(User.class, user.getId());
        assertThat(loaded.getNickname()).isEqualTo("든든이");
        assertThat(loaded.getBaselineMealKcal()).isEqualByComparingTo("650");
        assertThat(loaded.getRestrictions()).isEqualTo("[]");
        assertThat(loaded.isNotificationEnabled()).isTrue();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
    }

    @Test
    void goal_status_is_stored_as_the_native_enum_value() {
        User user = new User("든든이", new BigDecimal("650.00"));
        em.persist(user);
        UserGoal goal = new UserGoal(user, new BigDecimal("72.50"));
        em.persist(goal);
        em.flush();
        em.clear();

        Object stored = em.createNativeQuery("select status::text from user_goals where id = :id")
                .setParameter("id", goal.getId())
                .getSingleResult();
        assertThat(stored).isEqualTo("ACTIVE");
        assertThat(em.find(UserGoal.class, goal.getId()).getStatus()).isEqualTo(GoalStatus.ACTIVE);
    }

    @Test
    void jsonb_column_accepts_a_json_array() {
        User user = new User("든든이", new BigDecimal("650.00"));
        user.setRestrictions("[\"땅콩\"]");
        em.persist(user);
        em.flush();
        em.clear();

        Object type = em.createNativeQuery("select jsonb_typeof(restrictions) from users where id = :id")
                .setParameter("id", user.getId())
                .getSingleResult();
        assertThat(type).isEqualTo("array");
    }
}
