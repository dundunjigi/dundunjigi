package com.dundunjigi.be.core.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * DB 접속. 없거나 형식이 틀리면 부팅 시점에 죽는다 — 런타임에 이상하게 죽는 것보다 낫다.
 *
 * @param url 자격증명을 뺀 {@code host:port/dbname}. 비밀번호를 URL 에 섞으면 로그 · 트레이스에 샌다.
 */
@Validated
@ConfigurationProperties("db")
public record DbProperties(
        @NotBlank String url,
        @NotBlank String user,
        @NotBlank String password,
        @Min(1) int poolSize,
        @Min(0) int maxOverflow) {}
