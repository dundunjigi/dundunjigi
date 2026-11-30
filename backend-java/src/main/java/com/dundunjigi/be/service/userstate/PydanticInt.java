package com.dundunjigi.be.service.userstate;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * pydantic v2 lax 모드의 {@code int | None} 처럼 JSON 노드를 읽는다 (UserStatesContractTest 로 Python 과 맞춘 규칙).
 *
 * <ul>
 *   <li>null → 없음
 *   <li>불리언 → 1 / 0
 *   <li>숫자 → 소수부가 0 이면 정수 (3.0 · 3e0 받음, 2.5 거부)
 *   <li>문자열 → 앞뒤 공백을 떼고 정수, 또는 "정수.0…" (" 3 " · "3.0" 받음, "3." · "2.5" · "" 거부)
 *   <li>Infinity · NaN (1e400 등) · 그 외(배열 · 객체) → 거부
 * </ul>
 */
final class PydanticInt {

    private static final Pattern INT_STRING = Pattern.compile("^[+-]?\\d+(\\.0+)?$");

    private PydanticInt() {}

    /** double 로 읽힌 숫자가 Infinity · NaN 인가. JSON 의 1e400 은 Jackson 에서 DoubleNode(Infinity) 가 된다. */
    static boolean isNonFinite(JsonNode node) {
        return (node.isDouble() || node.isFloat()) && !Double.isFinite(node.doubleValue());
    }

    static Integer parse(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return null;
        }
        BigDecimal v;
        if (node.isBoolean()) {
            return node.booleanValue() ? 1 : 0;
        } else if (node.isNumber()) {
            if (isNonFinite(node)) { // 1e400 → Infinity. decimalValue() 가 던져 500 이 되지 않게
                throw new RequestValidationError(field, "finite");
            }
            v = node.decimalValue();
        } else if (node.isString()) {
            String s = node.asString().strip();
            if (!INT_STRING.matcher(s).matches()) {
                throw new RequestValidationError(field, "int");
            }
            v = new BigDecimal(s);
        } else {
            throw new RequestValidationError(field, "int");
        }
        if (v.stripTrailingZeros().scale() > 0) {
            throw new RequestValidationError(field, "int");
        }
        try {
            return v.intValueExact();
        } catch (ArithmeticException e) {
            throw new RequestValidationError(field, "int");
        }
    }
}
