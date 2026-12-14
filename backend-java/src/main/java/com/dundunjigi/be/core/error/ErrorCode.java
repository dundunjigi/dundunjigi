package com.dundunjigi.be.core.error;

/**
 * API 에러 코드. FE 는 HTTP status 가 아니라 이 값으로 분기한다.
 *
 * <p>진실의 출처는 리포 밖의 API 명세서이고, Python {@code backend/app/core/errors.py} 와 같은 집합이다.
 * 합의 없이 추가 · 변경하지 않는다. JSON 에는 상수 이름이 그대로 나간다.
 */
public enum ErrorCode {
    // 온보딩 선행조건 미충족 (409)
    PROFILE_REQUIRED,
    STAGE_NOT_SET,
    NOT_CONFIRMED,

    // 식사 분석 실패
    FOOD_NOT_RECOGNIZED, // 422
    /** 504. ApiError 로 status 를 직접 들고 나간다 — INTERNAL_ERROR 로 바꾸지 않는다. */
    ANALYSIS_TIMEOUT,

    // 결과는 있는데 단서가 붙는 경우 — HTTP 200. ApiError 로 던지지 않고 ApiResponse.okWithCode 로 싣는다.
    LOW_CONFIDENCE,
    NUTRITION_NOT_MATCHED,
    MEDICAL_QUESTION_DETECTED,
    FEEDBACK_GENERATION_FAILED,

    // 인증 · 검증 · 서버 오류 — 전 엔드포인트 공통
    UNAUTHORIZED,
    FORBIDDEN,
    USER_NOT_FOUND,
    NOT_FOUND,
    CONFLICT,
    BAD_REQUEST,
    VALIDATION_ERROR,
    INTERNAL_ERROR,
}
