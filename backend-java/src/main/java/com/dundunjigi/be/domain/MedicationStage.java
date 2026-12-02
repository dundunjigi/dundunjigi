package com.dundunjigi.be.domain;

/**
 * 투약 단계. 분류만 하고 용량 판단은 하지 않는다. 값은 Python {@code app.models.enums.MedicationStage} 와 같다.
 *
 * <p>DB native ENUM {@code medication_stage} 와 같은 다섯 값이다 — REDUCED 는 Alembic {@code 817327c34a0e} 에서 들어왔다.
 * TITRATION 은 "증량기" 가 아니라 <b>조정기</b>다 (중간 용량, 아직 정착 전 — 방향을 함의하지 않는다).
 * 판정 규칙은 {@code domain.medication.MedicationRules}.
 */
public enum MedicationStage {
    PRE_DOSE,
    INITIAL,
    TITRATION,
    MAINTENANCE,
    REDUCED,
}
