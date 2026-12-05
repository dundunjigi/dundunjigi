package com.dundunjigi.be.core.error;

/** 핸들러가 응답 래퍼로 바꿔 내보내는 도메인 예외. status 는 code 의 맥락이고, 분기의 진실은 code 다. */
public class ApiError extends RuntimeException {

    private final ErrorCode code;
    private final int httpStatus;

    public ApiError(ErrorCode code, String message, int httpStatus) {
        super(message);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public ErrorCode code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
