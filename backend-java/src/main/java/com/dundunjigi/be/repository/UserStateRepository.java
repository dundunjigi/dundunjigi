package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.user.UserState;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/** 정본 backend/app/crud/user_state.py — 정렬 · NULL 필터가 같아야 한다. 모두 ix_user_states_user_id_recorded_at 을 탄다. */
public interface UserStateRepository extends CrudRepository<UserState, UUID> {

    @Query("select s.weightKg from UserState s where s.userId = :userId and s.weightKg is not null order by s.recordedAt desc")
    List<BigDecimal> weightsNewestFirst(UUID userId, Limit limit);

    @Query("select s.weightKg from UserState s where s.userId = :userId and s.weightKg is not null and s.recordedAt < :before order by s.recordedAt desc")
    List<BigDecimal> weightsBeforeNewestFirst(UUID userId, OffsetDateTime before, Limit limit);

    @Query("select s from UserState s where s.userId = :userId order by s.recordedAt desc, s.createdAt desc, s.id desc")
    List<UserState> newestFirst(UUID userId, Limit limit);

    /** 체중이 적힌 가장 최근 기록의 체중. */
    default Optional<BigDecimal> latestWeight(UUID userId) {
        return weightsNewestFirst(userId, Limit.of(1)).stream().findFirst();
    }

    /** before 보다 앞선(미만) 체중 중 가장 최근. */
    default Optional<BigDecimal> latestWeightBefore(UUID userId, OffsetDateTime before) {
        return weightsBeforeNewestFirst(userId, before, Limit.of(1)).stream().findFirst();
    }

    /** 식사 시점 이전 체중. 이전 기록이 없으면 가장 최근에 적힌 체중을 쓴다. */
    default Optional<BigDecimal> weightAt(UUID userId, OffsetDateTime at) {
        return latestWeightBefore(userId, at).or(() -> latestWeight(userId));
    }

    /** recorded_at 이 가장 늦은 기록. 체중으로 거르지 않는다. 동률은 created_at, 그다음 id (결정성만). */
    default Optional<UserState> latest(UUID userId) {
        return newestFirst(userId, Limit.of(1)).stream().findFirst();
    }
}
