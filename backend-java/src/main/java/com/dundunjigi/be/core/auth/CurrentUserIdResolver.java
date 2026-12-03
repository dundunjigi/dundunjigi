package com.dundunjigi.be.core.auth;

import com.dundunjigi.be.core.config.AppProperties;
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

/** {@code @CurrentUserId UUID} 파라미터를 X-User-Id 헤더로 채운다. 판정은 {@link CurrentUserIds} 가 한다. */
public class CurrentUserIdResolver implements HandlerMethodArgumentResolver {

    private final CurrentUserIds ids;

    public CurrentUserIdResolver(AppProperties app) {
        this.ids = new CurrentUserIds(app);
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
        return ids.resolve(request);
    }

    /**
     * FastAPI 는 본문 파라미터가 있는 엔드포인트에서만 본문을 읽는다. {@code POST /meals}(multipart · JSON)는 이 리졸버를
     * 쓰지 않는다 — 본문을 직접 읽은 뒤 {@link CurrentUserIds} 를 부른다.
     */
    private static boolean hasRequestBody(MethodParameter parameter) {
        return Arrays.stream(parameter.getExecutable().getParameters())
                .anyMatch(p -> p.isAnnotationPresent(RequestBody.class));
    }
}
