package com.dundunjigi.be.core.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/**
 * 문자열 필드에 숫자 · 불리언이 오면 거부한다 — pydantic str 은 받지 않는다.
 * 열거형은 상수 이름과 정확히 같은 문자열만 받는다 — {@link StrictEnumDeserializer}.
 */
@Configuration
public class JsonConfig {

    @Bean
    JsonMapperBuilderCustomizer pythonLikeCoercion() {
        return b -> b.withCoercionConfig(LogicalType.Textual, c -> c
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .addModule(new SimpleModule("python-like-enums").setDeserializers(new StrictEnumDeserializer.Lookup()));
    }
}
