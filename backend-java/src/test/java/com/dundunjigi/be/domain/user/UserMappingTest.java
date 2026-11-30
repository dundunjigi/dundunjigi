package com.dundunjigi.be.domain.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.GoalStatus;
import com.dundunjigi.be.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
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
    void user_state_round_trips_jsonb_symptoms_and_db_rounding() {
        User u = new User("매핑", new BigDecimal("650"));
        em.persist(u);
        UserState st = new UserState(u.getId(), new BigDecimal("78.456"), OffsetDateTime.parse("2026-11-30T00:00:00Z"),
                3, List.of(new GiSymptom(GiSymptomCode.NAUSEA, GiSeverity.MILD)), "메모");
        em.persist(st);
        em.flush();
        em.refresh(st);
        assertThat(st.getWeightKg()).isEqualByComparingTo("78.46"); // Numeric(5,2) 반올림
        UUID stateId = st.getId();
        em.clear();

        UserState read = em.find(UserState.class, stateId);
        assertThat(read.getGiSymptoms()).containsExactly(new GiSymptom(GiSymptomCode.NAUSEA, GiSeverity.MILD));
        assertThat(read.getCreatedAt()).isNotNull();
    }

    @Test
    void medication_record_maps_under_validate() {
        // 부팅이 validate 를 통과하면 매핑이 맞다. 쿼리 한 번으로 컬럼 이름도 확인한다.
        assertThat(em.createQuery("select count(m) from MedicationRecord m", Long.class).getSingleResult())
                .isNotNull();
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
