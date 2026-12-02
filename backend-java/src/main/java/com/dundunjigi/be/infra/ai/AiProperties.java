package com.dundunjigi.be.infra.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * AI Service 접속 설정 — Python {@code AiSettings}.
 *
 * @param stubScenario ai-stub 실패 경로 손잡이. 비어 있으면 헤더를 보내지 않는다.
 */
@Validated
@ConfigurationProperties("ai")
public record AiProperties(@NotBlank String serviceBaseUrl, @Positive double timeoutSec, String stubScenario) {}
