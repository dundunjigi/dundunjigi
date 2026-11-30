package com.dundunjigi.be.domain;

/**
 * 투약 단계. 분류만 하고 용량 판단은 하지 않는다. 값은 Python {@code app.models.enums.MedicationStage} 와 같다.
 *
 * <p>DB native ENUM {@code medication_stage} 에는 아직 {@code REDUCED} 가 없다 (Python 쪽 TODO 와 같은 상태).
 * 엔티티에 매핑할 때 그 마이그레이션이 먼저다.
 */
public enum MedicationStage {
    PRE_DOSE,
    INITIAL,
    TITRATION,
    MAINTENANCE,
    REDUCED,
}
