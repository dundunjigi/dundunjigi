package com.dundunjigi.be.core.response;

import com.dundunjigi.be.core.error.ErrorCode;

/**
 * 공통 응답 래퍼 {@code { success, data, error }}. 세 키는 null 이어도 항상 나간다.
 *
 * <p>성공 응답은 컨트롤러가 직접 {@link #ok} 로 감싼다 — 자동 래핑하지 않는다(OpenAPI 가 실제와 어긋난다).
 */
public record ApiResponse<T>(boolean success, T data, ErrorBody error) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    /**
     * 성공 응답에 도메인 코드를 함께 싣는다(HTTP 200). LOW_CONFIDENCE · NUTRITION_NOT_MATCHED ·
     * MEDICAL_QUESTION_DETECTED · FEEDBACK_GENERATION_FAILED 가 여기로 나간다. error 가 있다고 실패가 아니다.
     */
    public static <T> ApiResponse<T> okWithCode(T data, ErrorCode code, String message) {
        return new ApiResponse<>(true, data, new ErrorBody(code, message));
    }

    public static ApiResponse<Void> failure(ErrorCode code, String message) {
        return new ApiResponse<>(false, null, new ErrorBody(code, message));
    }
}
