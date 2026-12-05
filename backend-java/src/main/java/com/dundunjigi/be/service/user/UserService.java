package com.dundunjigi.be.service.user;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.user.User;
import com.dundunjigi.be.domain.user.UserState;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.repository.UserRepository;
import com.dundunjigi.be.repository.UserStateRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 프로필. 정본 backend/app/services/user.py.
 *
 * <p>체중은 users 에 없다. user_states 가 유일한 출처이고, 응답의 weightKg 는 가장 최근 기록에서 읽는다.
 */
@Service
public class UserService {

    private final UserRepository users;
    private final UserStateRepository states;
    private final MedicationRecordRepository medications;
    private final EntityManager em;
    private final Clock clock;

    public UserService(UserRepository users, UserStateRepository states,
                       MedicationRecordRepository medications, EntityManager em, Clock clock) {
        this.users = users;
        this.states = states;
        this.medications = medications;
        this.em = em;
        this.clock = clock;
    }

    /** 사용자를 만들고 첫 체중을 user_states 에 남긴다 — 한 트랜잭션. */
    @Transactional
    public ProfileCreated createProfile(ProfileCreateRequest r) {
        User user = users.save(new User(r.nickname(), r.heightCm(), r.baselineIntake()));
        states.save(new UserState(user.getId(), r.weightKg(), OffsetDateTime.now(clock), null, List.of(), null));
        em.flush();
        em.refresh(user); // DB 반올림(Numeric) · created_at 을 DB 값으로 — Python db.refresh 자리
        UserProfile p = profile(user);
        return new ProfileCreated(p.userId(), p.nickname(), p.heightCm(), p.weightKg(), p.baselineIntake(),
                p.onboardingStatus(), PythonTime.pydanticIso(user.getCreatedAt()));
    }

    @Transactional(readOnly = true)
    public UserProfile getMe(UUID userId) {
        return profile(find(userId));
    }

    /** 준 필드만 바꾼다. 체중은 users 를 고치지 않고 새 기록을 남긴다. */
    @Transactional
    public UserProfile updateMe(UUID userId, ProfileUpdateRequest r) {
        User user = find(userId);
        if (r.nickname() != null) {
            user.setNickname(r.nickname());
        }
        if (r.heightCm() != null) {
            user.setHeightCm(r.heightCm());
        }
        if (r.baselineIntake() != null) {
            user.setBaselineMealKcal(r.baselineIntake());
        }
        if (r.weightKg() != null) {
            states.save(new UserState(userId, r.weightKg(), OffsetDateTime.now(clock), null, List.of(), null));
        }
        em.flush();
        em.refresh(user);
        return profile(user);
    }

    private User find(UUID userId) {
        return users.findById(userId)
                .orElseThrow(() -> new ApiError(ErrorCode.USER_NOT_FOUND, "사용자를 찾을 수 없습니다.", 404));
    }

    private UserProfile profile(User u) {
        return new UserProfile(u.getId(), u.getNickname(), toDouble(u.getHeightCm()),
                states.latestWeight(u.getId()).map(BigDecimal::doubleValue).orElse(null),
                u.getBaselineMealKcal().doubleValue(), onboarding(u));
    }

    /** height 없음 → PROFILE_REQUIRED, 현재 투약 행 없음 → MEDICATION_REQUIRED, 아니면 READY. */
    private OnboardingStatus onboarding(User u) {
        if (u.getHeightCm() == null) {
            return OnboardingStatus.PROFILE_REQUIRED;
        }
        if (!medications.existsByUserIdAndEffectiveToIsNull(u.getId())) {
            return OnboardingStatus.MEDICATION_REQUIRED;
        }
        return OnboardingStatus.READY;
    }

    private static Double toDouble(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
