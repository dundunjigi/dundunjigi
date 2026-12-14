package com.dundunjigi.be.domain.scoring;

import com.dundunjigi.be.domain.NutrientState;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 저장 · 응답에 내보내는 값의 반올림과 성분 상태 판정. 정본은 Python {@code backend/app/services/evaluation/__init__.py}
 * 의 {@code _rounded_ratio} · {@code _shown_target} · {@code _state}. 채점({@link RuleEngine})은 반올림 <b>전</b> 값을 쓴다.
 */
public final class ScoreDisplay {

    private ScoreDisplay() {}

    /**
     * 섭취 비율을 저장 · 비교용으로 소수 둘째 자리에서 HALF_UP 반올림한다.
     * 저장한 값과 다시 계산한 값을 비교하므로(재확정 시 문장 무효화 판단) 같은 자리수여야 한다.
     */
    public static BigDecimal roundedRatio(BigDecimal ratio) {
        return ratio == null ? null : ratio.setScale(2, RoundingMode.HALF_UP);
    }

    /** 화면에 내보내는 목표치 — 소수 1자리 HALF_UP. 표시와 {@link #nutrientState} 판정이 <b>같은 값</b>을 쓴다. */
    public static BigDecimal shownTarget(BigDecimal target) {
        return target == null ? null : target.setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 목표 대비 현재 위치. {@code target} 은 <b>화면에 보이는 목표</b>({@link #shownTarget})여야 한다 —
     * 반올림 전 값과 비교하면 {@code 8.3 / 8.3} 인데 SHORT 가 나간다.
     *
     * @param isLimit 목표가 아니라 한도인 성분(나트륨). 넘으면 OVER, 모자란 건 문제가 아니다
     */
    public static NutrientState nutrientState(BigDecimal current, BigDecimal target, boolean isLimit) {
        if (current == null || target == null) {
            return null;
        }
        if (isLimit) {
            return current.compareTo(target) > 0 ? NutrientState.OVER : NutrientState.OK;
        }
        return current.compareTo(target) < 0 ? NutrientState.SHORT : NutrientState.OK;
    }
}
