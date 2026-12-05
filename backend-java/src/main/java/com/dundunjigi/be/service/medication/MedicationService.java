package com.dundunjigi.be.service.medication;

import static com.dundunjigi.be.domain.medication.MedicationRules.MAX_BACKDATE_DAYS;
import static com.dundunjigi.be.domain.medication.MedicationRules.RULE_VERSION;
import static com.dundunjigi.be.domain.medication.MedicationRules.STAGE_REASONS;
import static com.dundunjigi.be.domain.medication.MedicationRules.countDoses;
import static com.dundunjigi.be.domain.medication.MedicationRules.doseContext;
import static com.dundunjigi.be.domain.medication.MedicationRules.doseDirection;
import static com.dundunjigi.be.domain.medication.MedicationRules.judgeStage;
import static com.dundunjigi.be.domain.medication.MedicationRules.predictNextDose;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.medication.DoseContext;
import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.domain.medication.MedicationRecord;
import com.dundunjigi.be.domain.medication.MedicationRules.NextDose;
import com.dundunjigi.be.repository.MedicationRecordRepository;
import com.dundunjigi.be.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 투약 등록 · 정정 · 조회. 정본 backend/app/services/medication.py 의 「3. 유스케이스」.
 *
 * <p><b>행 하나 = 용량 변경 1건</b>, <b>회차는 날짜로 계산한다</b> ({@code floor((today - startedAt) / 7) + 1}).
 * 전체 투약 시작일은 가장 오래된 행의 effective_from 이다. "오늘" 은 주입된 {@link Clock} 의 <b>KST 날짜</b>다
 * (Python {@code today_kst()}) — 컨테이너 시간대를 쓰면 KST 00:00~08:59 에 하루 밀린다.
 *
 * <p>요청 본문 검증(422)은 컨트롤러가 {@code from(JsonNode)} 로 끝낸 뒤 들어온다 — 사용자 확인(404)보다 먼저다.
 */
@Service
public class MedicationService {

    private final UserRepository users;
    private final MedicationRecordRepository records;
    private final EntityManager em;
    private final Clock clock;

    public MedicationService(UserRepository users, MedicationRecordRepository records, EntityManager em, Clock clock) {
        this.users = users;
        this.records = records;
        this.em = em;
        this.clock = clock;
    }

    /**
     * 투약 <b>등록</b>. INSERT 만 한다 — 잘못 넣은 값을 고치는 건 PATCH 다. 세 갈래:
     * <ol>
     *   <li>기록이 없다 → 첫 행을 연다 (effective_from = startedAt, 생략하면 오늘)
     *   <li>약 · 용량이 그대로다 → 행을 안 만든다. 단계만 오늘 기준으로 다시 판정해 저장한다
     *   <li>바뀌었다 → 현재 행을 어제로 닫고 오늘 새 행을 연다 (같은 날 다시 바꾸면 409 — 정정이다)
     * </ol>
     * startedAt 은 첫 등록에서만 쓴다. 기록이 있는데 다른 값이 오면 409 (미래 날짜여도 409 가 먼저다).
     */
    @Transactional
    public MedicationStateView register(UUID userId, MedicationRegisterRequest req) {
        ensureUser(userId);
        LocalDate today = today();
        LocalDate startedAt = req.startedAt();
        Optional<MedicationRecord> found = records.findByUserIdAndEffectiveToIsNull(userId);

        if (found.isPresent()) {
            Optional<MedicationRecord> first = records.findFirstByUserIdOrderByEffectiveFromAscCreatedAtAsc(userId);
            if (startedAt != null && first.isPresent() && !first.get().getEffectiveFrom().equals(startedAt)) {
                throw new ApiError(ErrorCode.CONFLICT,
                        "투약 시작일은 등록 이후 바꿀 수 없습니다. 정정은 PATCH 를 써 주세요.", 409);
            }
        } else if (startedAt != null && startedAt.isAfter(today)) {
            // Python FutureStartDateError → HTTPException(422, detail=str(exc))
            throw new ApiError(ErrorCode.VALIDATION_ERROR,
                    "투약 시작일 " + startedAt + " 이 오늘 " + today + " 보다 미래다", 422);
        }

        if (found.isEmpty()) {
            LocalDate from = startedAt != null ? startedAt : today;
            MedicationRecord record = records.save(new MedicationRecord(userId, req.drug(), req.doseMg(),
                    // 그 구간이 시작될 때의 회차 — 과거 시작일로 등록하면 이미 그만큼 맞아 온 것이다
                    countDoses(from, today),
                    judgeStage(req.drug(), req.doseMg(), null, Math.max(1, countDoses(from, today))),
                    from));
            em.flush();
            // 첫 등록은 PRE_DOSE 에서 넘어온 것이라 단계도 용량도 바뀐 것으로 본다
            return registerView(userId, record, true, true, null, today);
        }

        MedicationRecord current = found.get();
        boolean unchanged = current.getDrugName().equals(req.drug().value())
                && current.getDoseMg().compareTo(req.doseMg()) == 0;
        if (unchanged) {
            // 행은 안 만든다. 다만 같은 용량으로 회차를 채우면 정착이라 단계는 바뀔 수 있다
            MedicationStage restaged = restage(userId, current, today);
            boolean stageChanged = restaged != current.getStage();
            current.setStage(restaged);
            return registerView(userId, current, false, stageChanged, null, today);
        }

        // 오늘 연 행을 오늘 또 바꾸는 건 정정이다 — 막지 않으면 effective_from > effective_to 인 행이 남는다
        if (!current.getEffectiveFrom().isBefore(today)) {
            throw new ApiError(ErrorCode.CONFLICT,
                    "오늘 등록한 투약은 같은 날 다시 등록할 수 없습니다. 정정은 PATCH 를 써 주세요.", 409);
        }

        LocalDate changeDate = today; // 명세 body 에 '언제 바꿨는지' 자리가 없다
        DoseContext context = doseContext(req.drug(), req.doseMg(), records.listDosesDesc(userId), changeDate, today);
        current.close(changeDate.minusDays(1));
        em.flush(); // 부분 UNIQUE 인덱스를 풀어야 새 현재 행을 열 수 있다

        LocalDate start = records.findDosingStartDate(userId);
        MedicationRecord record = records.save(new MedicationRecord(userId, req.drug(), req.doseMg(),
                // 앞 행 +1 이 아니라 바꾼 날의 회차 — doseCount 와 단위가 같다
                countDoses(start != null ? start : changeDate, changeDate),
                judgeStage(req.drug(), req.doseMg(), context),
                changeDate));
        em.flush();
        // 방향의 기준은 직전 행의 용량이 아니라 previousDifferentDose 의 답이다 — 약물이 바뀌면 null(MAINTAIN)이라
        // dose-events 와 같은 답이 나온다
        return registerView(userId, record, true, record.getStage() != current.getStage(),
                context.previousDifferentDoseMg(), today);
    }

    /**
     * 잘못 넣은 값을 고친다 (UPDATE). 이력을 만들지 않는다. 과거 행도 고칠 수 있다.
     *
     * <p>순서가 Python 과 같아야 한다: 사용자(404) → 그 사용자의 행을 잠가 읽기(404) → 날짜 검사(409) → 이웃 검사(409) →
     * 캐스케이드가 쓸 행 잠금 → 반영 → flush → 고친 행 이후 단계 재판정 · 모든 행 회차 재계산.
     */
    @Transactional
    public MedicationCorrectedView correct(UUID userId, UUID recordId, MedicationCorrectRequest req) {
        LocalDate today = today();
        ensureUser(userId);
        MedicationRecord record = records.findOwnedForUpdate(userId, recordId)
                // 없는 id 와 남의 id 를 같게 응답한다 — 구분하면 남의 id 가 있는지 떠볼 수 있다
                .orElseThrow(() -> new ApiError(ErrorCode.NOT_FOUND,
                        "medication " + recordId + " 를 찾을 수 없습니다.", 404));

        MedicationStage beforeStage = record.getStage();
        LocalDate beforeFrom = record.getEffectiveFrom();

        // 날짜 검사가 먼저다 — 뒤로 가면 잘못된 날짜 요청에 "앞 기록과 같아집니다" 가 나간다
        if (req.effectiveFrom() != null) {
            checkEffectiveFrom(userId, record, req.effectiveFrom(), today);
        }
        checkNeighbours(userId, record, req);

        LocalDate lockFrom = req.effectiveFrom() != null && req.effectiveFrom().isBefore(beforeFrom)
                ? req.effectiveFrom() : beforeFrom;
        records.lockFrom(userId, lockFrom);

        if (req.effectiveFrom() != null) {
            record.setEffectiveFrom(req.effectiveFrom());
        }
        if (req.drug() != null) {
            record.setDrug(req.drug());
        }
        if (req.doseMg() != null) {
            record.setDoseMg(req.doseMg());
        }
        if (req.injectionCount() != null) {
            record.setInjectionCount(req.injectionCount());
        }
        // 뒤 행을 판정할 때 정정된 값이 보이게 먼저 쓴다 (Python 은 autoflush 가 꺼져 있어 명시 flush)
        em.flush();

        // 회차는 전체 시작일에 매달려 있어 모든 행이 대상이다. 단계는 고친 행 이후만.
        LocalDate start = records.findDosingStartDate(userId);
        LocalDate restageFrom = record.getEffectiveFrom().isBefore(beforeFrom) ? record.getEffectiveFrom() : beforeFrom;
        boolean cascadeChanged = false;
        for (MedicationRecord row : records.findByUserIdOrderByEffectiveFromAscCreatedAtAsc(userId)) {
            if (!row.getEffectiveFrom().isBefore(restageFrom)) {
                MedicationStage restaged = restage(userId, row, today);
                if (!row.getId().equals(record.getId()) && restaged != row.getStage()) {
                    cascadeChanged = true;
                }
                row.setStage(restaged);
            }
            // 사용자가 이 행의 회차를 직접 말했으면 그 값이 이긴다
            if (start != null && !(row.getId().equals(record.getId()) && req.injectionCount() != null)) {
                row.setInjectionCount(countDoses(start, row.getEffectiveFrom()));
            }
        }
        em.flush();

        return new MedicationCorrectedView(record.getId(), record.drug(), record.getDoseMg().doubleValue(),
                record.getInjectionCount(), record.getEffectiveFrom(), record.getEffectiveTo(), record.getStage(),
                STAGE_REASONS.get(record.getStage()), record.getStage() != beforeStage || cascadeChanged, RULE_VERSION);
    }

    /**
     * GET /medications/current. 단계를 저장값에서 읽지 않고 <b>오늘 기준으로 다시 판정</b>한다 — 시간만 지나도 단계는 바뀐다.
     * 조회는 쓰지 않는다. 기록이 없으면 409 STAGE_NOT_SET (명세), 없는 사용자는 그보다 먼저 404.
     */
    @Transactional(readOnly = true)
    public MedicationStateView current(UUID userId) {
        return current(userId, today());
    }

    /** {@link #current(UUID)} 와 같은 계산. 홈이 "오늘" 과 "몇 분 전" 을 같은 순간에서 뽑으려고 날짜를 넘긴다. */
    @Transactional(readOnly = true)
    public MedicationStateView current(UUID userId, LocalDate today) {
        ensureUser(userId);
        MedicationRecord current = records.findByUserIdAndEffectiveToIsNull(userId)
                .orElseThrow(() -> new ApiError(ErrorCode.STAGE_NOT_SET, "투약 정보가 아직 등록되지 않았습니다.", 409));
        LocalDate start = records.findDosingStartDate(userId);
        LocalDate startedAt = start != null ? start : current.getEffectiveFrom();
        NextDose next = predictNextDose(startedAt, today);
        MedicationStage stage = restage(userId, current, today);
        return new MedicationStateView(current.getId(), current.drug(), current.getDoseMg().doubleValue(), startedAt,
                countDoses(startedAt, today), next.date(), next.daysUntil(), stage, STAGE_REASONS.get(stage),
                RULE_VERSION, false, null, false, decidedAt());
    }

    /**
     * GET /medications/dose-events — 오래된 순. 방향은 저장하지 않고 바로 앞 행과 비교한다. 약물이 바뀌면 비교 기준이
     * 없어 MAINTAIN 이다. 기록이 없으면 빈 목록.
     */
    @Transactional(readOnly = true)
    public DoseEventsView doseEvents(UUID userId) {
        ensureUser(userId);
        List<DoseEventView> events = new ArrayList<>();
        MedicationRecord previous = null;
        for (MedicationRecord r : records.findByUserIdOrderByEffectiveFromAscCreatedAtAsc(userId)) {
            boolean sameDrug = previous != null && previous.getDrugName().equals(r.getDrugName());
            events.add(new DoseEventView(r.getId(), r.getDoseMg().doubleValue(),
                    doseDirection(r.getDoseMg(), sameDrug ? previous.getDoseMg() : null), r.getEffectiveFrom()));
            previous = r;
        }
        return new DoseEventsView(events);
    }

    /**
     * 저장된 행을 오늘 기준으로 다시 판정한다. 닫힌 행도 된다 — 이력은 그 행보다 앞선 구간만(자기 자신 제외),
     * 회차 앵커는 min(구간 끝, 오늘).
     */
    private MedicationStage restage(UUID userId, MedicationRecord r, LocalDate today) {
        DrugName drug = r.drug();
        LocalDate asOf = r.getEffectiveTo() != null && r.getEffectiveTo().isBefore(today) ? r.getEffectiveTo() : today;
        DoseContext context = doseContext(drug, r.getDoseMg(),
                records.listDosesDescBefore(userId, r.getId(), r.getEffectiveFrom()), r.getEffectiveFrom(), asOf);
        return judgeStage(drug, r.getDoseMg(), context);
    }

    /** POST 응답. 단계는 register 가 행에 박아 둔 값을 읽기만 한다 — 한 요청에서 두 번 판정하지 않는다. */
    private MedicationStateView registerView(UUID userId, MedicationRecord record, boolean doseChanged,
                                             boolean stageChanged, BigDecimal previousDoseMg, LocalDate today) {
        LocalDate start = records.findDosingStartDate(userId);
        LocalDate startedAt = start != null ? start : record.getEffectiveFrom();
        NextDose next = predictNextDose(startedAt, today);
        DoseEventView event = doseChanged
                ? new DoseEventView(record.getId(), record.getDoseMg().doubleValue(),
                        doseDirection(record.getDoseMg(), previousDoseMg), record.getEffectiveFrom())
                : null;
        return new MedicationStateView(record.getId(), record.drug(), record.getDoseMg().doubleValue(), startedAt,
                countDoses(startedAt, today), next.date(), next.daysUntil(), record.getStage(),
                STAGE_REASONS.get(record.getStage()), RULE_VERSION, doseChanged, event, stageChanged, decidedAt());
    }

    /**
     * 정정 후 이웃 구간과 (약물, 용량) 이 같아지면 409. POST 의 "같은 값이면 행을 안 만든다" 불변식을 정정이 깨지 않게 한다.
     * 이웃은 정정 <b>전</b> 날짜 기준이다 (Python 과 같다).
     */
    private void checkNeighbours(UUID userId, MedicationRecord record, MedicationCorrectRequest req) {
        String drug = req.drug() != null ? req.drug().value() : record.getDrugName();
        BigDecimal dose = req.doseMg() != null ? req.doseMg() : record.getDoseMg();
        neighbourCheck(records.findFirstByUserIdAndEffectiveFromLessThanOrderByEffectiveFromDesc(
                userId, record.getEffectiveFrom()), drug, dose, "앞");
        neighbourCheck(records.findFirstByUserIdAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                userId, record.getEffectiveFrom()), drug, dose, "뒤");
    }

    private static void neighbourCheck(Optional<MedicationRecord> neighbour, String drug, BigDecimal dose, String where) {
        if (neighbour.isPresent() && neighbour.get().getDrugName().equals(drug)
                && neighbour.get().getDoseMg().compareTo(dose) == 0) {
            throw new ApiError(ErrorCode.CONFLICT, where + " 기록과 약물·용량이 같아집니다 — 그 구간에는 용량 변경이"
                    + " 없었던 것이므로 이 기록이 아니라 그쪽을 고쳐야 합니다.", 409);
        }
    }

    /**
     * 구간 시작일을 옮겨도 되는지. 이 행과 바로 앞 행만 본다 (연쇄가 아니다): 앞 구간과 겹치지 않는가, 자기 구간 끝
     * (현재 행이면 오늘)을 넘지 않는가, 첫 행이면 {@code MAX_BACKDATE_DAYS} 보다 과거가 아닌가.
     */
    private void checkEffectiveFrom(UUID userId, MedicationRecord record, LocalDate newFrom, LocalDate today) {
        Optional<MedicationRecord> previous = records.findFirstByUserIdAndEffectiveFromLessThanOrderByEffectiveFromDesc(
                userId, record.getEffectiveFrom());
        if (previous.isPresent()) {
            LocalDate prevTo = previous.get().getEffectiveTo();
            if (prevTo == null) {
                throw new ApiError(ErrorCode.CONFLICT, "앞 구간이 닫혀 있지 않아 시작일을 옮길 수 없습니다.", 409);
            }
            if (!newFrom.isAfter(prevTo)) {
                throw new ApiError(ErrorCode.CONFLICT, "앞 구간이 " + prevTo + " 에 끝나므로 그보다 뒤여야 합니다.", 409);
            }
        } else if (newFrom.isBefore(today.minusDays(MAX_BACKDATE_DAYS))) {
            throw new ApiError(ErrorCode.CONFLICT,
                    "투약 시작일은 " + MAX_BACKDATE_DAYS + " 일 이전으로 옮길 수 없습니다.", 409);
        }
        LocalDate limit = record.getEffectiveTo() != null ? record.getEffectiveTo() : today;
        if (newFrom.isAfter(limit)) {
            throw new ApiError(ErrorCode.CONFLICT, "이 구간의 시작일은 " + limit + " 보다 뒤일 수 없습니다.", 409);
        }
    }

    private void ensureUser(UUID userId) {
        if (!users.existsById(userId)) {
            throw new ApiError(ErrorCode.USER_NOT_FOUND, "사용자를 찾을 수 없습니다.", 404);
        }
    }

    /** Python {@code today_kst()}. */
    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), PythonTime.KST);
    }

    /** Python {@code datetime.now(timezone.utc)} 를 KstDatetime 으로 — {@code +09:00}. */
    private String decidedAt() {
        return PythonTime.kstIso(OffsetDateTime.now(clock));
    }
}
