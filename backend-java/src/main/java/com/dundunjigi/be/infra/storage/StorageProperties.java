package com.dundunjigi.be.infra.storage;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 파일 저장소 설정 — Python {@code StorageSettings} 의 일부.
 *
 * @param type {@code local} | {@code s3}. Java 는 M3a 에서 local 만 안다.
 * @param localBaseUrl local 구현이 워커에게 주는 URL 의 앞부분
 */
@Validated
@ConfigurationProperties("storage")
public record StorageProperties(@NotBlank String type, @NotBlank String localBaseUrl) {}
