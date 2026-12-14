package com.dundunjigi.be.domain.feedback;

import java.time.LocalDate;

/** 장기 피드백 큐 작업. 새로고침이 넣고 워커가 읽는다. */
public final class LongFeedbackTask {
    public static final String TYPE = "feedback.long";
    /** period_type=ALL 의 period_start 고정값(models.feedback.ALL_PERIOD_START) — 실제 시작일이 아니라 UNIQUE 키다. */
    public static final LocalDate ALL_PERIOD_START = LocalDate.of(1970, 1, 1);

    private LongFeedbackTask() {}
}
