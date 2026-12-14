package com.dundunjigi.be.infra.ai;

import java.util.Map;

/** 작업이 아는 AI 호출 모양 — HTTP 인지 가짜인지 모른다. */
public interface AiClient {
    /** 식사 분석 요청을 보내고 응답 JSON 을 그대로 돌려준다. 검증은 호출자가 한다. */
    Map<String, Object> analyzeMeal(Map<String, Object> request);

    default Map<String, Object> shortFeedback(Map<String, Object> request) {
        throw new UnsupportedOperationException("shortFeedback");
    }

    default Map<String, Object> longFeedback(Map<String, Object> request) {
        throw new UnsupportedOperationException("longFeedback");
    }

    default Map<String, Object> chat(Map<String, Object> request) {
        throw new UnsupportedOperationException("chat");
    }
}
