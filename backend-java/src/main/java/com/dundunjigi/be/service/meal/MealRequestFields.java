package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.PydanticDecimal;
import com.dundunjigi.be.core.validation.PydanticStrings;
import com.dundunjigi.be.domain.meal.MealEditing;
import java.math.BigDecimal;
import tools.jackson.databind.JsonNode;

/**
 * 식사 요청 본문의 공통 필드 규칙 (schemas/meal.py). 실패는 {@link RequestValidationError} 이고 {@code kind} 는 pydantic 의
 * 오류 type 이다 — {@code POST /meals} 의 items 오류 메시지({@code api.meal.PydanticItemsError})가 이 값으로 고른다.
 */
public final class MealRequestFields {

    /** 양 컬럼(Numeric(8, 2))의 최댓값. */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("999999.99");

    private MealRequestFields() {}

    /**
     * {@code Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=max)]}. 키가 없으면 missing,
     * 문자열이 아니면(명시 null 포함) string_type.
     */
    public static String text(JsonNode node, String field, int max) {
        if (node == null) {
            throw new RequestValidationError(field, "missing");
        }
        if (!node.isString()) {
            throw new RequestValidationError(field, "string_type");
        }
        String v = PydanticStrings.strip(node.asString());
        int length = PydanticStrings.length(v);
        if (length < 1) {
            throw new RequestValidationError(field, "string_too_short");
        }
        if (length > max) {
            throw new RequestValidationError(field, "string_too_long");
        }
        return v;
    }

    /**
     * {@code Amount = Annotated[Decimal, Field(gt=0, le=999999.99), AfterValidator(_to_column_scale)]} — 컬럼 자릿수로
     * 반올림한 값을 돌려준다. 키가 없으면 missing, 명시 null 은 decimal_type, 그 밖은 {@link PydanticDecimal} 의 kind
     * (finite · decimal_type · decimal_parsing) · greater_than · less_than_equal · value_error(반올림 후 0).
     */
    public static BigDecimal amount(JsonNode node, String field) {
        if (node == null) {
            throw new RequestValidationError(field, "missing");
        }
        if (node.isNull()) {
            throw new RequestValidationError(field, "decimal_type");
        }
        BigDecimal v = PydanticDecimal.parse(node, field);
        if (v.signum() <= 0) {
            throw new RequestValidationError(field, "greater_than");
        }
        if (v.compareTo(MAX_AMOUNT) > 0) {
            throw new RequestValidationError(field, "less_than_equal");
        }
        try {
            return MealEditing.toColumnScale(v);
        } catch (IllegalArgumentException e) {
            throw new RequestValidationError(field, "value_error");
        }
    }
}
