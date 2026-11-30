package com.dundunjigi.be.core.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param env     APP_ENV. local | production. production 이면 X-User-Id 이음새가 막힌다.
 * @param version APP_VERSION. 운영 릴리스 태그. 빈 값이면 /health 가 null 을 낸다.
 * @param gitSha  GIT_SHA. 이미지를 만든 전체 커밋 SHA. 배포 워크플로가 /health 에서 찾는다 — 자르지 않는다.
 */
@ConfigurationProperties("app")
public record AppProperties(String env, String version, String gitSha) {

    public boolean isProduction() {
        return "production".equals(env);
    }
}
