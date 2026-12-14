package com.dundunjigi.be.core.config;

import org.hibernate.cfg.MappingSettings;
import org.hibernate.type.format.jackson.Jackson3JsonFormatMapper;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSONB 컬럼(@JdbcTypeCode(SqlTypes.JSON))을 읽고 쓰는 Hibernate 의 JSON 매퍼.
 *
 * <p>Hibernate 는 Spring 의 JsonMapper 를 쓰지 않고 자기 기본 Jackson 3 매퍼를 만든다. 그 기본값이 모르는 키를
 * 거부해서, Python 이 JSONB 원소에 키를 더하면 Java 가 그 행을 못 읽는다(user_states 조회 전체가 500).
 * 두 BE 가 같은 행을 쓰는 동안 읽기는 모르는 키를 버린다 — 요청 검증(application.yml 의 엄격한 규칙)과는 별개다.
 * 그 밖의 설정은 Hibernate 기본(클래스패스 모듈 자동 등록)과 같다.
 */
@Configuration
public class JpaJsonConfig {

    @Bean
    HibernatePropertiesCustomizer lenientJsonFormatMapper() {
        JsonMapper mapper = JsonMapper.builder()
                .findAndAddModules()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        return props -> props.put(MappingSettings.JSON_FORMAT_MAPPER, new Jackson3JsonFormatMapper(mapper));
    }
}
