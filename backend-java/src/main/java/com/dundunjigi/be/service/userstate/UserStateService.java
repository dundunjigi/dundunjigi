package com.dundunjigi.be.service.userstate;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.core.validation.PydanticInt;
import com.dundunjigi.be.domain.user.GiSymptom;
import com.dundunjigi.be.domain.user.UserState;
import com.dundunjigi.be.repository.UserRepository;
import com.dundunjigi.be.repository.UserStateRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 컨디션 기록(user_states). 정본 backend/app/services/user_state.py. */
@Service
public class UserStateService {

    private final UserRepository users;
    private final UserStateRepository states;
    private final EntityManager em;
    private final Clock clock;

    public UserStateService(UserRepository users, UserStateRepository states, EntityManager em, Clock clock) {
        this.users = users;
        this.states = states;
        this.em = em;
        this.clock = clock;
    }

    /**
     * 컨디션 기록 1건을 저장하고 지난주 대비 체중 변화량을 붙여 돌려준다.
     *
     * <p>본문 검증(422)을 사용자 확인(404)보다 먼저 한다 — Python 은 pydantic 검증이 서비스 호출 전에 끝난다.
     */
    @Transactional
    public UserStateView create(UUID userId, UserStateCreateRequest r) {
        OffsetDateTime recordedAt = RecordedAtParser.parse(r.recordedAt(), clock);
        Integer appetite = appetite(r.appetiteLevel());
        List<GiSymptom> symptoms = symptoms(r.giSymptoms());
        ensureUser(userId);
        UserState s = states.save(new UserState(userId, r.weightKg(),
                recordedAt != null ? recordedAt : OffsetDateTime.now(clock), appetite, symptoms, r.note()));
        em.flush();
        em.refresh(s); // Numeric(5,2) 로 반올림된 저장값으로 응답 · 변화량 — Python db.refresh 와 같은 이유
        return view(s);
    }

    /** 가장 최근 기록 1건. 없으면 null (404 가 아니다). */
    @Transactional(readOnly = true)
    public UserStateView latest(UUID userId) {
        ensureUser(userId);
        return states.latest(userId).map(this::view).orElse(null);
    }

    private UserStateView view(UserState s) {
        return new UserStateView(s.getId(), toDouble(s.getWeightKg()), toDouble(weightChange(s)), "LAST_WEEK",
                s.getAppetiteLevel(), s.getGiSymptoms(), s.getNote(), PythonTime.kstIso(s.getRecordedAt()));
    }

    /**
     * 이번 체중 − (recordedAt 의 KST 날짜 − 6일 00:00 KST 미만) 가장 최근 체중. 소수 첫째 자리 HALF_UP (D3).
     * 기준은 서버 now 가 아니라 recordedAt. 비교 대상이 없으면 null.
     */
    private BigDecimal weightChange(UserState s) {
        if (s.getWeightKg() == null) {
            return null;
        }
        LocalDate day = s.getRecordedAt().atZoneSameInstant(PythonTime.KST).toLocalDate();
        OffsetDateTime cutoff = day.minusDays(6).atStartOfDay(PythonTime.KST).toOffsetDateTime();
        return states.latestWeightBefore(s.getUserId(), cutoff)
                .map(base -> s.getWeightKg().subtract(base).setScale(1, RoundingMode.HALF_UP))
                .orElse(null);
    }

    private void ensureUser(UUID userId) {
        if (!users.existsById(userId)) {
            throw new ApiError(ErrorCode.USER_NOT_FOUND, "사용자를 찾을 수 없습니다.", 404);
        }
    }

    /** pydantic lax int (3.0 · "3" · true 받음, 2.5 거부) 다음 ge=1, le=5. */
    private static Integer appetite(JsonNode node) {
        Integer v = PydanticInt.parse(node, "appetiteLevel");
        if (v != null && (v < 1 || v > 5)) {
            throw new RequestValidationError("appetiteLevel", "range");
        }
        return v;
    }

    /** 생략 → []. 같은 code 가 두 번이면 어느 강도가 맞는지 고를 수 없어 거부한다. */
    private static List<GiSymptom> symptoms(List<UserStateCreateRequest.Symptom> in) {
        if (in == null) {
            return List.of();
        }
        Set<Object> seen = new HashSet<>();
        for (UserStateCreateRequest.Symptom s : in) {
            if (!seen.add(s.code())) {
                throw new RequestValidationError("giSymptoms", "duplicate");
            }
        }
        return in.stream().map(s -> new GiSymptom(s.code(), s.severity())).toList();
    }

    private static Double toDouble(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
