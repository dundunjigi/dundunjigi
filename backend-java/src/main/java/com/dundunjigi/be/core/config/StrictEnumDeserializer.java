package com.dundunjigi.be.core.config;

import com.fasterxml.jackson.annotation.JsonValue;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleDeserializers;
import tools.jackson.databind.type.LogicalType;

/**
 * 요청 본문의 열거형을 Python str Enum 처럼 읽는다: 상수 이름과 글자 그대로 같은 문자열만 받는다.
 *
 * <p>Jackson 기본 EnumDeserializer 는 숫자(1)와 숫자 문자열("1")을 순번으로 읽고, 앞뒤 공백을 떼고(" NAUSEA") 다시 찾는다.
 * Python 은 셋 다 422 다 (UserStatesContractTest — 증상 code · severity). 기능 플래그로는 공백 허용을 끌 수 없어
 * 열거형 전부를 이 역직렬화기로 바꾼다. null 은 여기 오지 않는다(필드가 null 이 되고 @NotNull 이 본다).
 *
 * <p>상수 이름과 JSON 값이 다른 열거형(값이 한글인 {@code DrugName})은 {@code @JsonValue} 메서드의 값으로 읽는다 — 직렬화와
 * 같은 값이다. 그때도 글자 그대로 같은 문자열만 받는다.
 */
final class StrictEnumDeserializer extends StdScalarDeserializer<Object> {

    private final Map<String, Object> byName = new HashMap<>();

    StrictEnumDeserializer(Class<?> enumClass) {
        super(enumClass);
        Method jsonValue = jsonValueAccessor(enumClass);
        for (Object constant : enumClass.getEnumConstants()) {
            byName.put(jsonValue == null ? ((Enum<?>) constant).name() : String.valueOf(invoke(jsonValue, constant)),
                    constant);
        }
    }

    private static Method jsonValueAccessor(Class<?> enumClass) {
        for (Method m : enumClass.getMethods()) {
            JsonValue annotation = m.getAnnotation(JsonValue.class);
            if (annotation != null && annotation.value() && m.getParameterCount() == 0) {
                return m;
            }
        }
        return null;
    }

    private static Object invoke(Method m, Object target) {
        try {
            return m.invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("@JsonValue 를 읽을 수 없다: " + m, e);
        }
    }

    @Override
    public Object deserialize(JsonParser p, DeserializationContext ctxt) {
        if (p.hasToken(JsonToken.VALUE_STRING)) {
            Object value = byName.get(p.getString());
            if (value != null) {
                return value;
            }
            return ctxt.handleWeirdStringValue(handledType(), p.getString(), "열거형 이름이 아니다");
        }
        return ctxt.handleUnexpectedToken(handledType(), p);
    }

    @Override
    public LogicalType logicalType() {
        return LogicalType.Enum;
    }

    /** 모든 열거형 타입에 위 역직렬화기를 준다. */
    static final class Lookup extends SimpleDeserializers {
        @Override
        public ValueDeserializer<?> findEnumDeserializer(JavaType type, DeserializationConfig config,
                                                         BeanDescription.Supplier beanDescRef) {
            return new StrictEnumDeserializer(type.getRawClass());
        }
    }
}
