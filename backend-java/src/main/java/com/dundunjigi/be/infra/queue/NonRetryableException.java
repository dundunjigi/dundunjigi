package com.dundunjigi.be.infra.queue;

/**
 * 다시 해도 같은 결과인 실패. 핸들러가 이걸 던지면 attempts 를 기다리지 않고 곧바로 FAILED 로 격리한다.
 * (Python {@code NonRetryableError})
 *
 * <p>예: AI 가 4xx 로 요청을 거부했다 — 같은 요청은 몇 번을 보내도 같은 4xx 이고, 시도마다 LLM 비용이 든다.
 */
public class NonRetryableException extends RuntimeException {
    public NonRetryableException(String message) {
        super(message);
    }
}
