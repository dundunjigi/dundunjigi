package com.dundunjigi.be.domain.scoring;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Q/Q/S 채점기 — <b>순수 함수다.</b> DB 도 네트워크도 Spring 도 모른다. AI 가 죽어도 점수는 남는다.
 * 정본은 Python {@code backend/app/services/evaluation/rule_engine.py}, 규칙 문서는 {@code docs/be-qqs-scoring-rule.md}.
 *
 * <p><b>세 축을 합치지 않는다.</b> 단계별 차이는 곱셈 가중치가 아니라 {@link StageProfile} 기준선의 엄격함으로 낸다.
 *
 * <p><b>근거가 없으면 null 이다.</b> 0 을 쓰면 "못 쟀다" 와 "바닥이다" 가 같은 값이 된다.
 *
 * <p><b>수치는 Python {@code Decimal} 기본 컨텍스트와 똑같이 계산한다</b> — 유효숫자 28자리 · ROUND_HALF_EVEN 을
 * 연산마다 적용한다. Python 과 같은 순서로 같은 횟수만큼 반올림해야 경계에서 1점이 갈리지 않는다.
 * 거듭제곱은 정확히 계산한 뒤 한 번 반올림한다 (libmpdec 의 정수 지수 거듭제곱과 같다).
 * Python 출력과의 비교는 {@code PythonParityTest} 가 한다.
 */
public final class RuleEngine {

    /** Python {@code decimal.getcontext()} 기본값. */
    static final MathContext MC = new MathContext(28, RoundingMode.HALF_EVEN);

    /** 하루 기준량을 끼니 목표로 나누는 수. 하루 세 끼 가정이다. */
    public static final int MEALS_PER_DAY = 3;

    private static final BigDecimal MEALS = BigDecimal.valueOf(MEALS_PER_DAY);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /**
     * 단백질을 가장 무겁게 본다 — 투약 중 근손실 방지가 핵심이다. 나트륨은 한도를 넘기면 바로 깎이는 제한 영양소라
     * 식이섬유보다 무겁게, 식이섬유는 공공 DB 에 빈 값이 많고 시작기에 목표를 낮춰 둔 영양소라 가장 가볍게 둔다.
     */
    public static final QualityWeights QUALITY_WEIGHTS =
            new QualityWeights(new BigDecimal("0.5"), new BigDecimal("0.2"), new BigDecimal("0.3"));

    private RuleEngine() {}

    /** 0~1 비율을 0~100 정수로. 범위 밖은 자른다. 반올림은 HALF_EVEN (Python {@code to_integral_value}). */
    static int asScore(BigDecimal fraction) {
        BigDecimal clamped = fraction.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return clamped.multiply(HUNDRED, MC).setScale(0, RoundingMode.HALF_EVEN).intValueExact();
    }

    /** 사용자가 말한 포만감을 그대로 쓴다 (0~100 으로 자른다). 주관 지표라 서버가 보정할 근거가 없다. */
    public static Integer scoreSatiety(Integer satietyAfterPct) {
        if (satietyAfterPct == null) {
            return null;
        }
        return Math.max(0, Math.min(100, satietyAfterPct));
    }

    /** 평소 한 끼 대비 섭취 비율(%). 분모는 개인 baseline 이다. 기준이 없거나 0 이하면 null. */
    public static BigDecimal intakeRatioPct(BigDecimal mealKcal, BigDecimal baselineMealKcal) {
        if (mealKcal == null || baselineMealKcal == null || baselineMealKcal.signum() <= 0) {
            return null;
        }
        return mealKcal.divide(baselineMealKcal, MC).multiply(HUNDRED, MC);
    }

    /**
     * 구간 안이면 100, 벗어나면 구간 끝과의 비율을 그 쪽 k 로 제곱한다. 차이(%p)가 아니라 배수로 본다.
     * 0점은 아무것도 먹지 않았을 때뿐이다.
     */
    public static Integer scoreQuantity(BigDecimal ratioPct, QuantityBand band) {
        if (ratioPct == null) {
            return null;
        }
        if (ratioPct.compareTo(band.lo()) < 0) {
            return asScore(pow(ratioPct.divide(band.lo(), MC), band.kUnder()));
        }
        if (ratioPct.compareTo(band.hi()) > 0) {
            return asScore(pow(band.hi().divide(ratioPct, MC), band.kOver()));
        }
        return 100;
    }

    /** 하루 기준 ÷ 3. 단백질만 체중에 따라 달라지고, 체중을 모르면(null · 0 이하) 단백질 목표가 없다. */
    public static MealTargets mealTargets(DailyTargets daily, BigDecimal weightKg) {
        BigDecimal protein = weightKg == null || weightKg.signum() <= 0
                ? null
                : weightKg.multiply(daily.proteinGPerKg(), MC).divide(MEALS, MC);
        return new MealTargets(protein, daily.fiberG().divide(MEALS, MC), daily.sodiumMg().divide(MEALS, MC));
    }

    /**
     * NRF 방식: 권장 영양소는 목표 대비 충족도(상한 1), 제한 영양소(나트륨)는 (한도 ÷ 먹은 양)².
     * <b>단백질은 필수다</b> — 없으면 null. 식이섬유 · 나트륨이 null 이면 <b>빼고</b> 남은 가중치로 다시 나눈다.
     */
    public static Integer scoreQuality(BigDecimal proteinG, BigDecimal fiberG, BigDecimal sodiumMg, MealTargets targets) {
        if (proteinG == null || targets.proteinG() == null) {
            return null;
        }
        List<BigDecimal[]> subs = new ArrayList<>(3);
        subs.add(new BigDecimal[] {QUALITY_WEIGHTS.protein(), capAtOne(proteinG.divide(targets.proteinG(), MC))});
        if (fiberG != null) {
            subs.add(new BigDecimal[] {QUALITY_WEIGHTS.fiber(), capAtOne(fiberG.divide(targets.fiberG(), MC))});
        }
        if (sodiumMg != null) {
            BigDecimal sodium = sodiumMg.compareTo(targets.sodiumMg()) <= 0
                    ? BigDecimal.ONE
                    : pow(targets.sodiumMg().divide(sodiumMg, MC), 2);
            subs.add(new BigDecimal[] {QUALITY_WEIGHTS.sodium(), sodium});
        }
        // Python 의 sum(..., Decimal(0)) 과 같은 순서로 더한다 — 0 부터 하나씩, 매번 반올림.
        BigDecimal totalWeight = BigDecimal.ZERO;
        BigDecimal weighted = BigDecimal.ZERO;
        for (BigDecimal[] wv : subs) {
            totalWeight = totalWeight.add(wv[0], MC);
        }
        for (BigDecimal[] wv : subs) {
            weighted = weighted.add(wv[0].multiply(wv[1], MC), MC);
        }
        return asScore(weighted.divide(totalWeight, MC));
    }

    /** 세 축을 <b>따로</b> 매긴다. */
    public static Scores evaluate(StageProfile profile, MealInput meal) {
        return new Scores(
                scoreQuantity(intakeRatioPct(meal.mealKcal(), meal.baselineMealKcal()), profile.quantity()),
                scoreQuality(meal.proteinG(), meal.fiberG(), meal.sodiumMg(),
                        mealTargets(profile.daily(), meal.weightKg())),
                scoreSatiety(meal.satietyAfterPct()));
    }

    /** Python {@code min(Decimal(1), x)}: 같으면 왼쪽(1)을 돌려준다 — 값은 같으므로 결과에 차이가 없다. */
    private static BigDecimal capAtOne(BigDecimal value) {
        return value.compareTo(BigDecimal.ONE) > 0 ? BigDecimal.ONE : value;
    }

    private static BigDecimal pow(BigDecimal base, int exponent) {
        return base.pow(exponent).round(MC);
    }
}
