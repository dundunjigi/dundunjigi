package com.dundunjigi.be.domain.medication;

import static com.dundunjigi.be.domain.MedicationStage.INITIAL;
import static com.dundunjigi.be.domain.MedicationStage.MAINTENANCE;
import static com.dundunjigi.be.domain.MedicationStage.REDUCED;
import static com.dundunjigi.be.domain.MedicationStage.TITRATION;
import static com.dundunjigi.be.domain.medication.MedicationRules.DOSE_INTERVAL_DAYS;
import static com.dundunjigi.be.domain.medication.MedicationRules.DOSE_LADDERS;
import static com.dundunjigi.be.domain.medication.MedicationRules.ESCALATION_DOSES;
import static com.dundunjigi.be.domain.medication.MedicationRules.MAINTENANCE_STREAK;
import static com.dundunjigi.be.domain.medication.MedicationRules.STAGE_REASONS;
import static com.dundunjigi.be.domain.medication.MedicationRules.countDoses;
import static com.dundunjigi.be.domain.medication.MedicationRules.doseContext;
import static com.dundunjigi.be.domain.medication.MedicationRules.doseDirection;
import static com.dundunjigi.be.domain.medication.MedicationRules.judgeStage;
import static com.dundunjigi.be.domain.medication.MedicationRules.predictNextDose;
import static com.dundunjigi.be.domain.medication.MedicationRules.previousDifferentDose;
import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.MedicationStage;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Python {@code app/tests/test_medication_stage.py} 를 옮긴 것 — 경계값을 표로 고정한다.
 * 사다리나 MAINTENANCE_STREAK 를 바꾸면 여기가 먼저 깨져야 한다 (Python 과 같은 PR 에서).
 */
class MedicationRulesTest {

    static final DrugName WEGOVY = DrugName.WEGOVY;
    static final DrugName MOUNJARO = DrugName.MOUNJARO;

    /** 위고비 이력. 최신이 먼저다. */
    static List<PastDose> w(String... values) {
        return Arrays.stream(values).map(v -> new PastDose(WEGOVY.value(), new BigDecimal(v))).toList();
    }

    static List<PastDose> m(String... values) {
        return Arrays.stream(values).map(v -> new PastDose(MOUNJARO.value(), new BigDecimal(v))).toList();
    }

    static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    // ── previousDifferentDose ──

    static Stream<Arguments> previousDifferentDoseCases() {
        return Stream.of(
                Arguments.of("0.25", w(), null),                       // 첫 투약
                Arguments.of("0.5", w("0.5"), null),                   // 쭉 같은 용량
                Arguments.of("0.5", w("0.5", "0.5", "0.5"), null),
                Arguments.of("1.0", w("0.5", "0.5", "0.25"), "0.5"),   // 바뀌는 지점에서 멈춘다
                Arguments.of("1.0", w("1.0", "0.5", "0.5"), "0.5"),
                Arguments.of("1.7", w("2.4", "2.4"), "2.4"),           // 감량
                Arguments.of("1.7", w("1.7", "1.7", "2.4"), "2.4"));
    }

    @ParameterizedTest
    @MethodSource("previousDifferentDoseCases")
    void previousDifferentDoseStopsAtFirstDifferentDose(String dose, List<PastDose> previous, String expected) {
        BigDecimal got = previousDifferentDose(WEGOVY, d(dose), previous);
        if (expected == null) {
            assertThat(got).isNull();
        } else {
            assertThat(got).isEqualByComparingTo(expected);
        }
    }

    /** Python Decimal 의 == 는 자릿수를 보지 않는다 — DB 의 1.000 과 요청의 1.0 은 같은 용량이다. */
    @Test
    void sameDoseWithDifferentScaleIsTheSameDose() {
        assertThat(previousDifferentDose(WEGOVY, d("1.0"), w("1.000", "0.500"))).isEqualByComparingTo("0.5");
        assertThat(doseDirection(d("1.0"), d("1.000"))).isEqualTo(DoseDirection.MAINTAIN);
    }

    // ── sameDoseStreak: 행이 아니라 날짜에서 ──

    @ParameterizedTest
    @CsvSource({"0,1", "6,1", "7,2", "20,3", "21,4", "28,5", "35,6"})
    void streakCountsDosesNotRows(int daysSinceChange, int expectedStreak) {
        LocalDate changeDay = LocalDate.of(2026, 3, 2);
        DoseContext context = doseContext(WEGOVY, d("1.0"), w("0.5"), changeDay, changeDay.plusDays(daysSinceChange));
        assertThat(context.sameDoseStreak()).isEqualTo(expectedStreak);
        assertThat(context.previousDifferentDoseMg()).isEqualByComparingTo("0.5");
    }

    @Test
    void streakIsOneWhenChangeDateIsAheadOfToday() {
        DoseContext context = doseContext(WEGOVY, d("1.0"), List.of(), LocalDate.of(2026, 3, 9), LocalDate.of(2026, 3, 2));
        assertThat(context.sameDoseStreak()).isEqualTo(1);
    }

    // ── 약물 전환 ──

    @Test
    void drugSwitchCutsHistory() {
        assertThat(previousDifferentDose(WEGOVY, d("2.4"), m("15", "15"))).isNull();
    }

    @Test
    void returningToPreviousDrugDoesNotRejoinOldRun() {
        List<PastDose> previous = new ArrayList<>(m("7.5", "5.0"));
        previous.addAll(w("1.7", "1.7", "1.7"));
        assertThat(previousDifferentDose(WEGOVY, d("1.7"), previous)).isNull();
    }

    // ── judgeStage: 사다리 위치 ──

    @ParameterizedTest
    @CsvSource({
        "WEGOVY,0.25,INITIAL", "WEGOVY,0.5,TITRATION", "WEGOVY,1.0,TITRATION", "WEGOVY,1.7,TITRATION",
        "WEGOVY,2.4,MAINTENANCE",
        "MOUNJARO,2.5,INITIAL", "MOUNJARO,7.5,TITRATION", "MOUNJARO,15,MAINTENANCE",
        "WEGOVY,0.1,INITIAL", "WEGOVY,0.75,TITRATION", "WEGOVY,3.0,MAINTENANCE",
        // 자릿수가 달라도 같은 칸 (Numeric(6,3) 으로 읽은 값)
        "WEGOVY,0.250,INITIAL", "WEGOVY,2.400,MAINTENANCE", "MOUNJARO,15.000,MAINTENANCE",
    })
    void judgeStageByLadderPosition(DrugName drug, String dose, MedicationStage expected) {
        assertThat(judgeStage(drug, d(dose), null, 1)).isEqualTo(expected);
    }

    // ── judgeStage: 정착 축 ──

    static Stream<Arguments> settleCases() {
        return Stream.of(
                Arguments.of(1, TITRATION),
                Arguments.of(MAINTENANCE_STREAK - 1, TITRATION),
                Arguments.of(MAINTENANCE_STREAK, MAINTENANCE),
                Arguments.of(MAINTENANCE_STREAK + 1, MAINTENANCE));
    }

    @ParameterizedTest
    @MethodSource("settleCases")
    void streakPromotesMiddleDoseToMaintenance(int streak, MedicationStage expected) {
        assertThat(judgeStage(WEGOVY, d("1.7"), null, streak)).isEqualTo(expected);
    }

    @Test
    void firstRungStaysInitialHoweverLong() {
        assertThat(judgeStage(WEGOVY, d("0.25"), null, MAINTENANCE_STREAK * 3)).isEqualTo(INITIAL);
    }

    // ── judgeStage: 감량 축 ──

    static Stream<Arguments> reducedCases() {
        return Stream.of(
                Arguments.of(1, REDUCED),
                Arguments.of(MAINTENANCE_STREAK - 1, REDUCED),
                Arguments.of(MAINTENANCE_STREAK, MAINTENANCE));
    }

    @ParameterizedTest
    @MethodSource("reducedCases")
    void reducedLastsUntilSettled(int streak, MedicationStage expected) {
        assertThat(judgeStage(WEGOVY, d("1.7"), d("2.4"), streak)).isEqualTo(expected);
    }

    @Test
    void increaseIsNotReduced() {
        assertThat(judgeStage(WEGOVY, d("1.7"), d("1.0"), 1)).isEqualTo(TITRATION);
    }

    @Test
    void reductionToFirstRungIsReducedNotInitial() {
        assertThat(judgeStage(WEGOVY, d("0.25"), d("1.0"), 1)).isEqualTo(REDUCED);
    }

    // ── 시나리오: 표준 증량 경로 ──

    @Test
    void standardEscalationPath() {
        LocalDate start = LocalDate.of(2026, 1, 5);
        // (용량, 시작 주차, 직전의 다른 용량, 머무는 주차)
        Object[][] rungs = {
            {"0.25", 0, null, 4},
            {"0.5", 4, "0.25", 4},
            {"1.0", 8, "0.5", 4},
            {"1.7", 12, "1.0", 2},
        };
        List<MedicationStage> stages = new ArrayList<>();
        for (Object[] rung : rungs) {
            String dose = (String) rung[0];
            LocalDate changeDay = start.plusWeeks((Integer) rung[1]);
            List<PastDose> previous = rung[2] == null ? List.of() : w((String) rung[2]);
            for (int week = 0; week < (Integer) rung[3]; week++) {
                DoseContext context = doseContext(WEGOVY, d(dose), previous, changeDay, changeDay.plusWeeks(week));
                stages.add(judgeStage(WEGOVY, d(dose), context));
            }
        }
        assertThat(stages).containsExactly(
                INITIAL, INITIAL, INITIAL, INITIAL,
                TITRATION, TITRATION, TITRATION, TITRATION,
                TITRATION, TITRATION, TITRATION, TITRATION,
                TITRATION, TITRATION);
    }

    @Test
    void streakBoundaryClearsNormalEscalation() {
        assertThat(MAINTENANCE_STREAK).isGreaterThan(ESCALATION_DOSES);
        assertThat(judgeStage(WEGOVY, d("1.0"), d("0.5"), ESCALATION_DOSES)).isEqualTo(TITRATION);
        assertThat(judgeStage(WEGOVY, d("1.0"), d("0.5"), ESCALATION_DOSES + 1)).isEqualTo(MAINTENANCE);
    }

    // ── 사다리 상수 ──

    @Test
    void everyDrugHasALadder() {
        assertThat(DOSE_LADDERS.keySet()).isEqualTo(EnumSet.allOf(DrugName.class));
    }

    @Test
    void laddersAreAscending() {
        DOSE_LADDERS.forEach((drug, ladder) ->
                assertThat(ladder).as(drug.name()).isSortedAccordingTo(BigDecimal::compareTo));
    }

    @Test
    void drugValuesAreTheKoreanNames() {
        assertThat(DrugName.WEGOVY.value()).isEqualTo("위고비");
        assertThat(DrugName.MOUNJARO.value()).isEqualTo("마운자로");
        assertThat(DrugName.fromValue("위고비")).contains(DrugName.WEGOVY);
        assertThat(DrugName.fromValue("WEGOVY")).isEmpty();
        assertThat(DrugName.fromValue(" 위고비")).isEmpty();
    }

    // ── 서버 계산 항목 ──

    static final LocalDate START = LocalDate.of(2026, 9, 1);

    @ParameterizedTest
    @CsvSource({"2026-09-01,1", "2026-09-07,1", "2026-09-08,2", "2026-09-15,3", "2026-11-10,11"})
    void doseCountCountsWeeksNotRows(LocalDate today, int expected) {
        assertThat(countDoses(START, today)).isEqualTo(expected);
    }

    /** Python {@code //} 는 내림 나눗셈이다 — 시작일이 미래면 0 이하. 단계 판정은 max(1, …) 로 감싼다. */
    @ParameterizedTest
    @CsvSource({"2026-08-31,0", "2026-08-25,0", "2026-08-24,-1"})
    void doseCountFloorsLikePython(LocalDate today, int expected) {
        assertThat(countDoses(START, today)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "2026-09-01,2026-09-08,7", "2026-09-07,2026-09-08,1", "2026-09-08,2026-09-15,7", "2026-09-14,2026-09-15,1",
    })
    void nextDoseFollowsTheSpecFormula(LocalDate today, LocalDate next, int dDay) {
        assertThat(predictNextDose(START, today)).isEqualTo(new MedicationRules.NextDose(next, dDay));
    }

    @Test
    void dDayNeverLeavesOneToSeven() {
        IntStream.range(0, 60).forEach(elapsed -> {
            int dDay = predictNextDose(START, START.plusDays(elapsed)).daysUntil();
            assertThat(dDay).as("elapsed " + elapsed).isBetween(1, DOSE_INTERVAL_DAYS);
        });
    }

    @ParameterizedTest
    @EnumSource(MedicationStage.class)
    void everyStageHasAReason(MedicationStage stage) {
        assertThat(STAGE_REASONS.get(stage)).isNotBlank();
    }

    /** 문구는 응답에 그대로 나간다 — Python STAGE_REASONS 와 글자까지 같다. */
    @Test
    void stageReasonsMatchPython() {
        assertThat(STAGE_REASONS).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                MedicationStage.PRE_DOSE, "아직 투약을 시작하기 전이에요",
                INITIAL, "몸이 약에 적응하는 구간",
                TITRATION, "용량을 맞춰가는 구간",
                MAINTENANCE, "약효가 줄고 식욕이 돌아오는 구간",
                REDUCED, "용량을 낮추고 다시 적응하는 구간"));
    }

    // ── 용량 변경 방향 ──

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
        "0.5,0.25,INCREASE", "1.7,1.0,INCREASE", "0.5,1.0,DECREASE", "1.7,2.4,DECREASE",
        "0.25,null,MAINTAIN", "1.0,1.0,MAINTAIN",
    })
    void directionComparesWithThePreviousDose(String dose, String previous, DoseDirection expected) {
        assertThat(doseDirection(d(dose), d(previous))).isEqualTo(expected);
    }
}
