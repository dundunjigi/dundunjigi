package com.dundunjigi.be.infra.ai;

import com.dundunjigi.be.infra.queue.NonRetryableException;

/** AI 가 요청 자체를 거부했다(4xx, 408 · 429 제외, 501). 같은 요청은 다시 보내도 같다. 본문은 메시지에 넣지 않는다. */
public class AiRequestRejectedException extends NonRetryableException {
    private final int statusCode;
    private final String path;

    public AiRequestRejectedException(int statusCode, String path) {
        super("AI 가 요청을 거부했다: " + statusCode + " " + path);
        this.statusCode = statusCode;
        this.path = path;
    }

    public int statusCode() { return statusCode; }

    public String path() { return path; }
}
