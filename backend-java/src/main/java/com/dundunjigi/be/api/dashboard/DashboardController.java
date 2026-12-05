package com.dundunjigi.be.api.dashboard;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.web.PythonQuery;
import com.dundunjigi.be.service.dashboard.DashboardService;
import com.dundunjigi.be.service.dashboard.DashboardView;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 대시보드 공개 API. 정본 backend/app/api/v1/endpoints/dashboard.py. */
@RestController
@RequestMapping("/api/v1")
public class DashboardController {

    private static final Set<String> PERIODS = Set.of("7d", "28d", "all");

    private final DashboardService dashboards;

    public DashboardController(DashboardService dashboards) {
        this.dashboards = dashboards;
    }

    /** 쿼리는 헤더(401)를 푼 뒤에 읽는다. 같은 키는 마지막 값({@link PythonQuery}). */
    @GetMapping("/dashboard")
    public ApiResponse<DashboardView> dashboard(@CurrentUserId UUID userId, HttpServletRequest request) {
        String period = PythonQuery.parse(request.getQueryString()).get("period").orElse("7d");
        if (!PERIODS.contains(period)) {
            throw new RequestValidationError("period", "pattern");
        }
        return ApiResponse.ok(dashboards.dashboard(userId, period));
    }
}
