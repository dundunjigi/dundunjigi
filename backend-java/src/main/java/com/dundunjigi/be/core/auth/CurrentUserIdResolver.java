package com.dundunjigi.be.core.auth;

import com.dundunjigi.be.core.config.AppProperties;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import java.util.UUID;
import org.springframework.core.MethodParameter;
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
}
