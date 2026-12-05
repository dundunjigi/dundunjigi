package com.dundunjigi.be.core.config;

import com.fasterxml.jackson.annotation.JsonValue;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
 * <p>상수 이름과 JSON 값이 다른 열거형(값이 한글인 {@code DrugName})은 {@code @JsonValue} 메서드 · 필드의 값으로 읽는다 — 직렬화와
 * 같은 값이다. 그때도 글자 그대로 같은 문자열만 받는다.
 */
final class StrictEnumDeserializer extends StdScalarDeserializer<Object> {

    private final Map<String, Object> byName = new HashMap<>();

    StrictEnumDeserializer(Class<?> enumClass) {
        super(enumClass);
        AccessibleObject jsonValue = jsonValueAccessor(enumClass);
        for (Object constant : enumClass.getEnumConstants()) {
            byName.put(jsonValue == null ? ((Enum<?>) constant).name() : String.valueOf(read(jsonValue, constant)),
                    constant);
        }
    }

    /**
     * Jackson 이 직렬화에 쓰는 것과 같은 자리 — 공개 여부와 상관없이 그 열거형이 선언한 {@code @JsonValue} 메서드(인자 없음)
     * 또는 필드. 공개 메서드만 보면 필드 · 비공개 메서드에 단 {@code @JsonValue} 를 놓치고 조용히 상수 이름으로 읽어
     * 직렬화와 역직렬화 값이 갈린다. 둘 이상이거나 인자가 있는 메서드면 실패한다 (Jackson 도 받지 않는다).
     */
    static AccessibleObject jsonValueAccessor(Class<?> enumClass) {
        List<AccessibleObject> found = new ArrayList<>();
        for (Method m : enumClass.getDeclaredMethods()) {
            JsonValue a = m.getAnnotation(JsonValue.class);
            if (a != null && a.value()) {
                if (m.getParameterCount() != 0) {
                    throw new IllegalStateException("@JsonValue 메서드에 인자가 있다: " + m);
                }
                found.add(m);
            }
        }
        for (Field f : enumClass.getDeclaredFields()) {
            JsonValue a = f.getAnnotation(JsonValue.class);
            if (a != null && a.value()) {
                found.add(f);
            }
        }
        if (found.size() > 1) {
            throw new IllegalStateException("@JsonValue 가 여럿이다: " + enumClass.getName());
        }
        if (found.isEmpty()) {
            return null;
        }
        AccessibleObject accessor = found.getFirst();
        accessor.setAccessible(true);
        return accessor;
    }

    private static Object read(AccessibleObject accessor, Object target) {
        try {
            return accessor instanceof Method m ? m.invoke(target) : ((Field) accessor).get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("@JsonValue 를 읽을 수 없다: " + accessor, e);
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
