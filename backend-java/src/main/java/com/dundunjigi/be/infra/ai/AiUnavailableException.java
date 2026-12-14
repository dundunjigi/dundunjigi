package com.dundunjigi.be.infra.ai;

/** 다시 해 볼 만한 AI 실패(5xx · 408 · 429 · 연결 · 타임아웃 · 응답 파싱). 메시지에 응답 본문을 넣지 않는다. */
public class AiUnavailableException extends RuntimeException {
    public AiUnavailableException(String message) {
        super(message);
    }
}
