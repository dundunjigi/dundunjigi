package com.dundunjigi.be.domain.meal;

import com.dundunjigi.be.core.text.PythonStrings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 식사 편집 규칙의 순수 함수 모음. Python {@code services/meal.py} · {@code schemas/meal.py} 의 같은 이름 함수. */
public final class MealEditing {

    public static final List<AnalysisStep> RECALCULATION_STEPS = List.of(
            new AnalysisStep("FOOD_RECOGNITION", "DONE"),
            new AnalysisStep("DB_MATCHING", "RUNNING"),
            new AnalysisStep("STAGE_RULE_APPLY", "PENDING"));
    public static final List<AnalysisStep> INITIAL_ANALYSIS_STEPS = List.of(
            new AnalysisStep("FOOD_RECOGNITION", "RUNNING"),
            new AnalysisStep("DB_MATCHING", "PENDING"),
            new AnalysisStep("STAGE_RULE_APPLY", "PENDING"));
    public static final List<AnalysisStep> EVALUATED_STEPS = List.of(
            new AnalysisStep("FOOD_RECOGNITION", "DONE"),
            new AnalysisStep("DB_MATCHING", "DONE"),
            new AnalysisStep("STAGE_RULE_APPLY", "DONE"));

    public static final int POLL_INTERVAL_MS = 1500;
    public static final int TIMEOUT_MS = 30000;

    private static final Set<String> GRAM_UNITS = Set.of("g", "G", "그램");
    private static final Set<String> MILLILITRE_UNITS = Set.of("ml", "mL", "ML", "밀리리터");

    private MealEditing() {}

    /** 고치기 전의 양 — (g 환산값, 숫자, 단위). */
    public record ResolvedAmount(BigDecimal amountG, BigDecimal amount, String unit) {}

    /** 지금 이 식사의 음식을 고칠 수 있는가. 식사 안 함은 불가, ANALYZING 은 재분석 중일 때만 가능. */
    public static boolean isEditable(boolean skipped, MealStatus status, boolean isRecalculation) {
        if (skipped) {
            return false;
        }
        if (status == MealStatus.REVIEW_REQUIRED || status == MealStatus.EVALUATED) {
            return true;
        }
        return status == MealStatus.ANALYZING && isRecalculation;
    }

    public static String notEditableMessage(boolean skipped, MealStatus status) {
        return skipped
                ? "식사 안 함으로 기록한 끼니는 음식을 고칠 수 없습니다. 지우고 다시 등록해 주세요."
                : status.name() + " 상태의 식사는 음식을 고칠 수 없습니다.";
    }

    /** 확인 여부의 센티넬은 {@code confirmed_amount} 다 — 확인됐으면 confirmed_*, 아니면 estimated_*. */
    public static ResolvedAmount resolvedAmount(MealItem item) {
        if (item.getConfirmedAmount() != null) {
            return new ResolvedAmount(item.getConfirmedAmountG(), item.getConfirmedAmount(), item.getConfirmedUnit());
        }
        return new ResolvedAmount(item.getEstimatedAmountG(), item.getEstimatedAmount(), item.getEstimatedUnit());
    }

    public static AmountKey amountKey(BigDecimal amountG, BigDecimal amount, String unit) {
        if (amountG != null) {
            return new AmountKey("g", compareText(amountG), canonicalUnit(unit));
        }
        return new AmountKey("raw", compareText(amount), canonicalUnit(unit));
    }

    public static String canonicalUnit(String unit) {
        if (unit == null) {
            return null;
        }
        String stripped = PythonStrings.strip(unit);
        if (GRAM_UNITS.contains(stripped)) {
            return "g";
        }
        if (MILLILITRE_UNITS.contains(stripped)) {
            return "ml";
        }
        return stripped;
    }

    /** 자릿수를 지운 비교용 문자열 — {@code format(v.normalize(), "f")}. */
    public static String compareText(BigDecimal v) {
        if (v == null) {
            return null;
        }
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }

    /** {@code str(Decimal)} — 이 경로의 값은 scale 2 · 3 이라 {@code toPlainString()} 과 같다. */
    public static String asText(BigDecimal v) {
        return v == null ? null : v.toPlainString();
    }

    public static String summarizeFoods(List<SelectedFood> foods) {
        return foods.stream()
                .map(f -> f.displayName() + " " + compareText(f.amount()) + f.unit())
                .collect(Collectors.joining(", "));
    }

    /** 상태별 고정 steps. */
    public static List<AnalysisStep> steps(MealStatus status, boolean isRecalculation, boolean skipped) {
        if (skipped || status == MealStatus.FAILED) {
            return List.of();
        }
        if (status == MealStatus.EVALUATED) {
            return EVALUATED_STEPS;
        }
        if (status == MealStatus.ANALYZING && !isRecalculation) {
            return INITIAL_ANALYSIS_STEPS;
        }
        return RECALCULATION_STEPS;
    }

    /** 컬럼 자릿수(Numeric(8, 2))로 반올림한다. Postgres 와 같은 HALF_UP, 0 이하면 거절. */
    public static BigDecimal toColumnScale(BigDecimal v) {
        BigDecimal scaled = v.setScale(2, RoundingMode.HALF_UP);
        if (scaled.signum() <= 0) {
            throw new IllegalArgumentException("amount 는 반올림 후에도 0 보다 커야 합니다.");
        }
        return scaled;
    }
}
