package com.dundunjigi.be.api.insight;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.web.PythonQuery;
import com.dundunjigi.be.domain.feedback.InsightPeriod;
import com.dundunjigi.be.service.insight.InsightRefreshView;
import com.dundunjigi.be.service.insight.InsightService;
import com.dundunjigi.be.service.insight.LongTermInsightView;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 장기 피드백 공개 API. 정본 backend/app/api/v1/endpoints/insights.py. */
@RestController
@RequestMapping("/api/v1/insights/long-term")
public class InsightController {

    private final InsightService insights;

    public InsightController(InsightService insights) {
        this.insights = insights;
    }

    /** 쿼리는 헤더(401)를 푼 뒤에 읽는다. 같은 키는 마지막 값({@link PythonQuery}). */
    @GetMapping
    public ApiResponse<LongTermInsightView> longTerm(@CurrentUserId UUID userId, HttpServletRequest request) {
        String value = PythonQuery.parse(request.getQueryString()).get("period").orElse("7d");
        InsightPeriod period = InsightPeriod.of(value)
                .orElseThrow(() -> new RequestValidationError("period", "pattern"));
        return ApiResponse.ok(insights.longTerm(userId, period));
    }

    /** 본문은 노드로 읽는다 — Python 모델은 모르는 필드를 무시해서 전역 Jackson 설정(거부)으로는 못 낸다. */
    @PostMapping("/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<InsightRefreshView> refresh(@CurrentUserId UUID userId, @RequestBody JsonNode body) {
        JsonNode value = BodyReader.lenient(body).get("period");
        InsightPeriod period = InsightPeriod.of(value != null && value.isString() ? value.asString() : null)
                .orElseThrow(() -> new RequestValidationError("period", "literal_error"));
        return ApiResponse.ok(insights.refresh(userId, period));
    }
}
