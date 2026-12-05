package com.dundunjigi.be.core.error;

/** Bean Validation 으로 표현하기 어려운 요청 검증 실패. 값은 싣지 않는다 — 필드 이름과 종류만. → 422 VALIDATION_ERROR. */
public class RequestValidationError extends RuntimeException {
    private final String field;
    private final String kind;

    public RequestValidationError(String field, String kind) {
        super(null, null, false, false);
        this.field = field;
        this.kind = kind;
    }

    public String field() {
        return field;
    }

    public String kind() {
        return kind;
    }
}
