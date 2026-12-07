package com.dundunjigi.be.domain.feedback;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Optional;

/** API 의 period 값. services.insight 의 _PERIOD_TYPES · _resolve_period. */
public enum InsightPeriod {
    WEEK("7d", FeedbackPeriodType.WEEKLY, 6),
    FOUR_WEEKS("28d", FeedbackPeriodType.MONTHLY, 27),
    ALL("all", FeedbackPeriodType.ALL, -1);

    private final String value;
    private final FeedbackPeriodType type;
    private final int daysBack;

    InsightPeriod(String value, FeedbackPeriodType type, int daysBack) {
        this.value = value;
        this.type = type;
        this.daysBack = daysBack;
    }

    public static Optional<InsightPeriod> of(String value) {
        return Arrays.stream(values()).filter(p -> p.value.equals(value)).findFirst();
    }

    public FeedbackPeriodType type() {
        return type;
    }

    /** 오늘을 포함한 시작일. {@code all} 은 하한이 없어 null. */
    public LocalDate from(LocalDate today) {
        return daysBack < 0 ? null : today.minusDays(daysBack);
    }
}
