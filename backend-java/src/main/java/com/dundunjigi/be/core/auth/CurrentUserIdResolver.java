package com.dundunjigi.be.core.auth;

import com.dundunjigi.be.core.config.AppProperties;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.web.JsonBodyFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** {@code @CurrentUserId UUID} 파라미터를 X-User-Id 헤더로 채운다. Python {@code core/deps.py} 와 같다. */
public class CurrentUserIdResolver implements HandlerMethodArgumentResolver {

    static final String HEADER = "X-User-Id";

    private final AppProperties app;

    public CurrentUserIdResolver(AppProperties app) {
        this.app = app;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentUserId.class)
                && UUID.class.equals(parameter.getParameterType());
    }

    @Override
    public UUID resolveArgument(
            MethodParameter parameter,
            ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            WebDataBinderFactory binderFactory) {
        // FastAPI 는 JSON 문법 오류(422)를 헤더(401)보다 먼저 본다. 값 검증은 헤더 다음이라 여기서 보지 않는다
        // (UsersContractTest.patch_broken_json_without_header · patch_invalid_value_with_bad_header).
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        if (request != null && hasRequestBody(parameter) && JsonBodyFilter.hasSyntaxError(request)) {
            throw new RequestValidationError("body", "json_invalid");
        }
        if (app.isProduction()) {
            // 타인의 UUID 로 민감 건강정보를 읽고 쓸 수 있다. 조용히 동작하느니 명확히 죽는다 → 500.
            throw new IllegalStateException(
                    "APP_ENV=production 에서 X-User-Id 인증 이음새를 쓸 수 없습니다. "
                            + "JWT 가 병합되기 전까지 공개 API 를 production 에 배포하지 마세요.");
        }
        String raw = webRequest.getHeader(HEADER);
        if (raw == null) {
            throw new ApiError(ErrorCode.UNAUTHORIZED, "X-User-Id 헤더가 필요합니다.", 401);
        }
        try {
            return PythonUuid.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new ApiError(ErrorCode.UNAUTHORIZED, "X-User-Id 형식이 올바르지 않습니다.", 401);
        }
    }

    /**
     * FastAPI 는 본문 파라미터가 있는 엔드포인트에서만 본문을 읽는다. {@code @RequestPart}(multipart, M3 식사 사진)는
     * 일부러 뺐다 — FastAPI 는 폼 엔드포인트의 본문을 JSON 으로 풀지 않는다.
     */
    private static boolean hasRequestBody(MethodParameter parameter) {
        return Arrays.stream(parameter.getExecutable().getParameters())
                .anyMatch(p -> p.isAnnotationPresent(RequestBody.class));
    }
}
