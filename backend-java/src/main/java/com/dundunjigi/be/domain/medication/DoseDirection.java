package com.dundunjigi.be.domain.medication;

/**
 * 이전 용량 대비 방향. 명세 {@code doseEvent.direction}. 정본 backend/app/schemas/medication.py::DoseDirection.
 *
 * <p>DB 에 저장하지 않는다 — 이전 행의 용량과 비교하면 언제든 다시 나오는 값이라 컬럼으로 두면 두 진실이 생긴다.
 */
public enum DoseDirection {
    INCREASE,
    DECREASE,
    /**
     * 비교할 이전 용량이 없다 — 첫 등록이거나 약물이 바뀌었다. "유지" 라는 뜻이 아니다.
     * 같은 용량으로 다시 보낸 경우는 여기 해당하지 않는다 — 그건 이벤트 자체가 안 생긴다.
     */
    MAINTAIN,
}
