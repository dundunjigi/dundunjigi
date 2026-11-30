package com.dundunjigi.be.domain.scoring;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.ScoreAxis;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 단계별 채점 기준선({@link #profileFor})과 강조축({@link #emphasisFor}). 정본은 Python
 * {@code backend/app/services/evaluation/stage_profile.py}, 수치 근거는 {@code docs/be-qqs-scoring-rule.md} 「6. 단계별 기준」.
 *
 * <p><b>둘은 역할이 다르다.</b> 기준선은 <b>점수를 바꾸는</b> 값이고, 강조축은 화면에서 어느 게이지를 앞세울지만 정한다.
 * 이 표를 바꾸면 {@link #STAGE_RULE_VERSION} 을 올린다 — Python 과 같은 PR 에서.
 */
public final class StageProfiles {

    /** 응답 {@code evidence.stageRuleVersion}. 기준선을 바꾸면 올린다. */
    public static final String STAGE_RULE_VERSION = "v3";
    /** 응답 {@code evidence.weightProfileVersion}. */
    public static final String WEIGHT_PROFILE_VERSION = "v3";

    /** KDRI 2025 만성질환위험감소섭취량. 단계 무관. */
    private static final BigDecimal SODIUM_MG_PER_DAY = new BigDecimal("2300");
    /** KDRI 2025 충분섭취량의 근거값. 성별 · 나이 컬럼이 없어 공통값. */
    private static final BigDecimal FIBER_G_PER_DAY = new BigDecimal("25");
    /** 공동 권고(Mozaffarian 2025) 감량 중 1.2–1.6 g/kg/일의 하한. */
    private static final BigDecimal PROTEIN_ON_DRUG = new BigDecimal("1.2");
    /** 시작 며칠 고섬유 회피 → 식이섬유 2/3. Python {@code 25 * 2 / 3} 과 같은 순서 · 반올림. */
    private static final BigDecimal FIBER_INITIAL =
            FIBER_G_PER_DAY.multiply(BigDecimal.TWO, RuleEngine.MC).divide(BigDecimal.valueOf(3), RuleEngine.MC);

    /** 구간 밖 감점 지수 기본값. 구간 끝의 1.5배(또는 2/3)에서 44점, 2배(또는 절반)에서 25점. */
    private static final int K = 2;
    /** 그 단계에서 위험한 쪽의 지수. 1.5배(또는 2/3)에서 20점, 2배(또는 절반)에서 6점. */
    private static final int K_STRICT = 4;

    private static final Map<MedicationStage, StageProfile> PROFILES = new EnumMap<>(MedicationStage.class);
    private static final Map<MedicationStage, List<ScoreAxis>> EMPHASIS = new EnumMap<>(MedicationStage.class);

    static {
        // 위험 없음 → 전부 기본값. 단백질은 KDRI 2025 권장섭취량.
        PROFILES.put(MedicationStage.PRE_DOSE, profile("85", "105", K, K,
                new BigDecimal("0.91"), FIBER_G_PER_DAY));
        // 부족 쪽 엄격 — 부작용으로 너무 적게 먹는다.
        PROFILES.put(MedicationStage.INITIAL, profile("70", "100", K_STRICT, K,
                PROTEIN_ON_DRUG, FIBER_INITIAL));
        // 부족 쪽 엄격 — 올릴 때마다 섭취가 줄어든다.
        PROFILES.put(MedicationStage.TITRATION, profile("60", "90", K_STRICT, K,
                PROTEIN_ON_DRUG, FIBER_G_PER_DAY));
        // 섭취 감소 16–39% → 평소의 61–84%. 위험 방향 없음.
        PROFILES.put(MedicationStage.MAINTENANCE, profile("60", "85", K, K,
                PROTEIN_ON_DRUG, FIBER_G_PER_DAY));
        // 초과 쪽 엄격 — 용량을 내리면 식욕이 돌아온다.
        PROFILES.put(MedicationStage.REDUCED, profile("65", "90", K, K_STRICT,
                PROTEIN_ON_DRUG, FIBER_G_PER_DAY));

        // 명세가 준 건 MAINTENANCE 하나뿐이고 나머지는 잠정값이다 (Python 주석 참고).
        // 점수가 있는 축만 걸러 내보내지 않는다 — 단계의 의미이지 오늘 매길 수 있는지가 아니다.
        EMPHASIS.put(MedicationStage.PRE_DOSE, List.of(ScoreAxis.QUANTITY));
        EMPHASIS.put(MedicationStage.INITIAL, List.of(ScoreAxis.QUALITY));
        EMPHASIS.put(MedicationStage.TITRATION, List.of(ScoreAxis.QUANTITY, ScoreAxis.QUALITY));
        EMPHASIS.put(MedicationStage.MAINTENANCE, List.of(ScoreAxis.SATIETY, ScoreAxis.QUALITY));
        EMPHASIS.put(MedicationStage.REDUCED, List.of(ScoreAxis.SATIETY));
    }

    private StageProfiles() {}

    /** 그 단계의 채점 기준선. ENUM 전체를 덮는다. */
    public static StageProfile profileFor(MedicationStage stage) {
        return PROFILES.get(stage);
    }

    /** 그 단계에서 강조할 축 (순서 있음). ENUM 전체를 덮는다. */
    public static List<ScoreAxis> emphasisFor(MedicationStage stage) {
        return EMPHASIS.get(stage);
    }

    private static StageProfile profile(String lo, String hi, int kUnder, int kOver,
                                        BigDecimal proteinPerKg, BigDecimal fiber) {
        return new StageProfile(
                new QuantityBand(new BigDecimal(lo), new BigDecimal(hi), kUnder, kOver),
                new DailyTargets(proteinPerKg, fiber, SODIUM_MG_PER_DAY));
    }
}
