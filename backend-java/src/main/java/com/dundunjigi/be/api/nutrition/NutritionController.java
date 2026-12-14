package com.dundunjigi.be.api.nutrition;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.PydanticIntString;
import com.dundunjigi.be.core.web.PythonQuery;
import com.dundunjigi.be.service.nutrition.NutritionCandidates;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 영양정보 폴백 API. 정본 backend/app/api/v1/endpoints/nutrition.py. */
@RestController
@RequestMapping("/api/v1")
public class NutritionController {

    /** 정규화 전 원문 길이(코드 포인트) 상한 — "사람이 식품명으로 칠 리 없는 길이" 를 막는 안전망. */
    static final int MAX_QUERY_LENGTH = 50;
    static final int DEFAULT_LIMIT = 5;
    static final BigInteger MIN_LIMIT = BigInteger.ONE;
    static final BigInteger MAX_LIMIT = BigInteger.valueOf(20);

    private final NutritionSearchService search;

    public NutritionController(NutritionSearchService search) {
        this.search = search;
    }

    /**
     * 사용자가 고를 공공 DB 후보. {@code userId} 는 쓰지 않지만 지우면 안 된다 — 인증 이음새를 태우는 유일한 자리다.
     *
     * <p>쿼리는 헤더를 푼 <b>뒤에</b> 직접 읽는다. FastAPI 는 의존성(X-User-Id, 401)을 쿼리 검증(422)보다 먼저 보고,
     * 같은 키가 여러 번 오면 마지막 값을 쓴다({@link PythonQuery}).
     */
    @GetMapping("/nutrition/candidates")
    public ApiResponse<NutritionCandidates> candidates(@CurrentUserId UUID userId, HttpServletRequest request) {
        PythonQuery query = PythonQuery.parse(request.getQueryString());
        String q = query.get("q").orElseThrow(() -> new RequestValidationError("q", "missing"));
        int length = q.codePointCount(0, q.length());
        if (length < 1 || length > MAX_QUERY_LENGTH) {
            throw new RequestValidationError("q", "length");
        }
        int limit = query.get("limit").map(NutritionController::limit).orElse(DEFAULT_LIMIT);
        return ApiResponse.ok(search.search(q, limit));
    }

    /** pydantic lax int + {@code ge=1, le=20}. */
    private static int limit(String raw) {
        BigInteger value = PydanticIntString.parse(raw)
                .orElseThrow(() -> new RequestValidationError("limit", "int"));
        if (value.compareTo(MIN_LIMIT) < 0 || value.compareTo(MAX_LIMIT) > 0) {
            throw new RequestValidationError("limit", "range");
        }
        return value.intValue();
    }
}
