package com.dundunjigi.be.core.validation;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.math.BigDecimal;
import java.math.BigInteger;
import tools.jackson.databind.JsonNode;

/**
 * pydantic v2 lax 모드의 {@code int | None} 처럼 JSON 노드를 읽는다 (UserStatesContractTest · MedicationsContractTest 로
 * Python 과 맞춘 규칙).
 *
 * <ul>
 *   <li>null → 없음
 *   <li>불리언 → 1 / 0
 *   <li>숫자 → 소수부가 0 이면 정수 (3.0 · 3e0 받음, 2.5 거부)
 *   <li>문자열 → {@link PydanticIntString} (" 3 " · "+3" · "3.0" · "1_0" 받음, "3." · "2.5" · "" 거부)
 *   <li>Infinity · NaN (1e400 등) · 그 외(배열 · 객체) → 거부
 * </ul>
 *
 * <p>Java {@code int} 를 넘는 값은 거부한다. Python 은 받고 뒤에서 DB INTEGER 오류(500)가 나거나 범위 검사(422)에 걸린다 —
 * 500 을 따라 하지 않는다 (의도된 차이, MedicationsContractTest).
 */
public final class PydanticInt {

    private PydanticInt() {}

    /** double 로 읽힌 숫자가 Infinity · NaN 인가. JSON 의 1e400 은 Jackson 에서 DoubleNode(Infinity) 가 된다. */
    public static boolean isNonFinite(JsonNode node) {
        return (node.isDouble() || node.isFloat()) && !Double.isFinite(node.doubleValue());
    }

    public static Integer parse(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.booleanValue() ? 1 : 0;
        }
        if (node.isNumber()) {
            if (isNonFinite(node)) { // 1e400 → Infinity. decimalValue() 가 던져 500 이 되지 않게
                throw new RequestValidationError(field, "finite");
            }
            BigDecimal v = node.decimalValue();
            if (v.stripTrailingZeros().scale() > 0) {
                throw new RequestValidationError(field, "int");
            }
            return exact(v.toBigInteger(), field);
        }
        if (node.isString()) {
            return exact(PydanticIntString.parse(node.asString())
                    .orElseThrow(() -> new RequestValidationError(field, "int")), field);
        }
        throw new RequestValidationError(field, "int");
    }

    private static Integer exact(BigInteger v, String field) {
        try {
            return v.intValueExact();
        } catch (ArithmeticException e) {
            throw new RequestValidationError(field, "int");
        }
    }
}
