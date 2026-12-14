package com.dundunjigi.be.domain.medication;

import com.dundunjigi.be.domain.MedicationStage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 투약 단계 판정 · 회차 계산 — 순수 함수. 정본 backend/app/services/medication.py 의 「1. 용량 사다리」 · 「2. 순수 함수」.
 *
 * <p>서비스가 아니라 {@code domain} 에 두는 이유: 투약 서비스와 대시보드(M4)가 같이 쓰는데, 서비스끼리는 참조할 수 없다
 * ({@code domain.scoring} 과 같은 이유). DB · 시계에 기대지 않는다 — "오늘" 은 호출자가 넘긴다.
 *
 * <p>절대 규칙 1: 여기서 하는 건 <b>분류</b>까지다. 증량 · 감량 · 단약 판단은 하지 않는다.
 *
 * <p>용량 비교는 전부 {@link BigDecimal#compareTo} 다 — Python {@code Decimal} 의 {@code ==} 는 자릿수를 보지 않는다
 * ({@code 1.0 == 1.000}). {@code equals} 를 쓰면 DB 의 {@code 1.000} 과 요청의 {@code 1.0} 이 달라진다.
 */
public final class MedicationRules {

    /**
     * 약물별 증량 사다리 (오름차순). ⚠️ 일반적으로 알려진 스케줄이고 팀 확정 전이다 (docs/be-medication-domain.md).
     * 의료 조언이 아니라 단계 <b>분류</b>용 경계값이다. 바꾸면 Python 과 같은 PR 에서 바꾸고 {@link #RULE_VERSION} 을 본다.
     */
    public static final Map<DrugName, List<BigDecimal>> DOSE_LADDERS = Collections.unmodifiableMap(new EnumMap<>(Map.of(
            DrugName.WEGOVY, ladder("0.25", "0.5", "1.0", "1.7", "2.4"),
            DrugName.MOUNJARO, ladder("2.5", "5.0", "7.5", "10", "12.5", "15"))));

    /** 투약 시작일을 과거로 옮길 수 있는 한계(일). 명세 근거가 없는 방어값 — 없으면 1900-01-01 이 들어와 6613 회차가 된다. */
    public static final int MAX_BACKDATE_DAYS = 365 * 5;

    /** 표준 투약 간격(일). 위고비 · 마운자로 둘 다 주 1회. doseCount · nextDoseDate 의 분모다. */
    public static final int DOSE_INTERVAL_DAYS = 7;

    /** 표준 증량에서 한 칸에 머무는 회차 (증량 간격 28일 / 투약 간격 7일). */
    public static final int ESCALATION_DOSES = 4;

    /**
     * 같은 용량으로 몇 회 연속 맞으면 '정착했다' 로 볼 것인가. 정상 증량의 최대 streak({@link #ESCALATION_DOSES})보다
     * 최소 한 칸 위여야 한다 — 그 이하면 정상 증량 중인 사람이 매 칸 한 번씩 유지기로 잡힌다.
     * 감량기(REDUCED) 지속 기간도 이 값이 정한다.
     */
    public static final int MAINTENANCE_STREAK = ESCALATION_DOSES + 1;

    /** 판정 규칙의 버전. 응답의 {@code ruleVersion}. 사다리나 판정 순서를 바꾸면 올린다 (팀 결정). */
    public static final String RULE_VERSION = "v1";

    /**
     * 단계를 사용자에게 설명하는 한 줄 (응답의 {@code stageReason}). Python 과 글자까지 같아야 한다.
     * 처방 톤 금지 — 지금 상태를 서술만 하고 "올려라/줄여라" 를 말하지 않는다.
     */
    public static final Map<MedicationStage, String> STAGE_REASONS = Collections.unmodifiableMap(new EnumMap<>(Map.of(
            MedicationStage.PRE_DOSE, "아직 투약을 시작하기 전이에요",
            MedicationStage.INITIAL, "몸이 약에 적응하는 구간",
            MedicationStage.TITRATION, "용량을 맞춰가는 구간",
            MedicationStage.MAINTENANCE, "약효가 줄고 식욕이 돌아오는 구간",
            MedicationStage.REDUCED, "용량을 낮추고 다시 적응하는 구간")));

    private MedicationRules() {}

    /**
     * 같은 약물 안에서 <b>직전의 다른 용량</b>. 없으면 null.
     *
     * <p>{@code previous} 는 이번 회차를 뺀 이력이고 <b>최신이 먼저</b>다. 최신부터 훑다가 먼저 오는 지점에서 멈춘다:
     * 약물이 다르면 거기서 이력이 끝나고(null), 용량이 다르면 그게 답이다. 약물 검사가 앞이라 약을 바꿨다 되돌아온
     * 경우에도 옛 구간과 이어붙지 않는다.
     */
    public static BigDecimal previousDifferentDose(DrugName drug, BigDecimal doseMg, List<PastDose> previous) {
        for (PastDose past : previous) {
            if (!drug.value().equals(past.drugName())) {
                return null;
            }
            if (past.doseMg().compareTo(doseMg) != 0) {
                return past.doseMg();
            }
        }
        return null;
    }

    /**
     * {@link #judgeStage} 에 넘길 두 값. streak 은 <b>날짜</b>에서(이 용량을 시작한 날부터 몇 회차인지 —
     * {@link #countDoses} 와 같은 공식, 앵커만 다르다), 직전 다른 용량은 <b>이력</b>에서 나온다.
     * {@code effectiveFrom} 이 오늘보다 뒤면 streak 은 1 이다.
     */
    public static DoseContext doseContext(DrugName drug, BigDecimal doseMg, List<PastDose> previous,
                                          LocalDate effectiveFrom, LocalDate today) {
        return new DoseContext(
                Math.max(1, countDoses(effectiveFrom, today)),
                previousDifferentDose(drug, doseMg, previous));
    }

    /**
     * 사다리 위 위치 + 직전 대비 방향 · 안정성으로 단계를 판정한다. <b>순서가 곧 규칙이다</b>:
     * <ol>
     *   <li>직전의 다른 용량보다 낮음 + 아직 정착 전 → REDUCED
     *   <li>첫 칸 이하 → INITIAL
     *   <li>마지막 칸 이상 → MAINTENANCE
     *   <li>같은 용량 연속 ≥ {@link #MAINTENANCE_STREAK} → MAINTENANCE
     *   <li>그 외 → TITRATION ("증량기" 가 아니라 "중간 용량, 아직 정착 전")
     * </ol>
     * 판정 근거: docs/be-medication-stage-rule.md
     */
    public static MedicationStage judgeStage(DrugName drug, BigDecimal doseMg, BigDecimal previousDifferentDoseMg,
                                             int sameDoseStreak) {
        List<BigDecimal> ladder = DOSE_LADDERS.get(drug);
        if (previousDifferentDoseMg != null && doseMg.compareTo(previousDifferentDoseMg) < 0
                && sameDoseStreak < MAINTENANCE_STREAK) {
            return MedicationStage.REDUCED;
        }
        if (doseMg.compareTo(ladder.getFirst()) <= 0) {
            return MedicationStage.INITIAL;
        }
        if (doseMg.compareTo(ladder.getLast()) >= 0) {
            return MedicationStage.MAINTENANCE;
        }
        if (sameDoseStreak >= MAINTENANCE_STREAK) {
            return MedicationStage.MAINTENANCE;
        }
        return MedicationStage.TITRATION;
    }

    /** {@link #judgeStage(DrugName, BigDecimal, BigDecimal, int)} 를 {@link DoseContext} 로. */
    public static MedicationStage judgeStage(DrugName drug, BigDecimal doseMg, DoseContext context) {
        return judgeStage(drug, doseMg, context.previousDifferentDoseMg(), context.sameDoseStreak());
    }

    /**
     * 투약 회차 — 명세 공식 {@code floor((today - startedAt) / 7) + 1}. 행을 세지 않는다.
     * 시작일이 미래면 0 이하가 나온다 — Python {@code //} 처럼 내림 나눗셈이다 (호출자가 막는다).
     */
    public static int countDoses(LocalDate startedAt, LocalDate today) {
        long days = ChronoUnit.DAYS.between(startedAt, today);
        return Math.toIntExact(Math.floorDiv(days, DOSE_INTERVAL_DAYS) + 1);
    }

    /**
     * (다음 투약 예정일, D-day). {@code nextDoseDate = startedAt + 7 × doseCount}, {@code daysUntil = nextDoseDate - today}.
     * 예정일이지 사실이 아니다. D-day 는 구조상 1~7 이다. 절대 규칙 1: 날짜 계산이지 "맞아라/맞지 마라" 가 아니다.
     */
    public static NextDose predictNextDose(LocalDate startedAt, LocalDate today) {
        LocalDate next = startedAt.plusDays((long) DOSE_INTERVAL_DAYS * countDoses(startedAt, today));
        return new NextDose(next, Math.toIntExact(ChronoUnit.DAYS.between(today, next)));
    }

    /** 다음 투약 예정일과 그날까지 남은 날. */
    public record NextDose(LocalDate date, int daysUntil) {}

    /**
     * 이전 용량 대비 방향. 이전 용량이 없으면(첫 등록 · 약물 전환) MAINTAIN. 같으면 MAINTAIN — 용량은 그대로인데
     * 이벤트가 생긴 경우 = 약물만 바뀌었다.
     */
    public static DoseDirection doseDirection(BigDecimal doseMg, BigDecimal previousDoseMg) {
        if (previousDoseMg == null) {
            return DoseDirection.MAINTAIN;
        }
        int c = doseMg.compareTo(previousDoseMg);
        if (c > 0) {
            return DoseDirection.INCREASE;
        }
        if (c < 0) {
            return DoseDirection.DECREASE;
        }
        return DoseDirection.MAINTAIN;
    }

    private static List<BigDecimal> ladder(String... values) {
        return Arrays.stream(values).map(BigDecimal::new).toList();
    }
}
