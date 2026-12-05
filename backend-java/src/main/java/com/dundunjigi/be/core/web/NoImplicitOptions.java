package com.dundunjigi.be.core.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring 이 OPTIONS 에 자동으로 답하는 200(Allow 헤더만)을 막고, 다른 안 받는 메서드처럼 405 로 낸다.
 *
 * <p>FastAPI 는 CORS 미들웨어가 없어 OPTIONS 도 405 {@code Method Not Allowed} 다. Caddy 의 path 매처는 메서드를
 * 보지 않아 java-routes 경로의 OPTIONS 가 Java 로 오므로 같게 맞춘다 (UsersContractTest.options_goes_through_the_same_rules).
 * {@code spring.mvc.dispatch-options-request=false} 로는 안 된다 — 그러면 서블릿 기본 doOptions 가 똑같이 200 을 낸다.
 *
 * <p>자동 응답 핸들러는 RequestMappingInfoHandlerMapping 안의 비공개 클래스라 이름으로 알아본다.
 * 컨트롤러가 OPTIONS 를 직접 매핑하면 그 핸들러는 이름이 달라 그대로 돈다. 없는 경로는 핸들러가 없어 404 그대로다.
 */
@Configuration
public class NoImplicitOptions implements WebMvcConfigurer {

    static final String IMPLICIT_HANDLER =
            "org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping$HttpOptionsHandler";

    // "/web/" · "/web" 은 WebAssetsConfig 의 view controller — OPTIONS 에 200 을 낸다
    private static final Set<String> STATIC_FILE_PATTERNS = Set.of("/media/**", "/web/**", "/web/", "/web");

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws HttpRequestMethodNotSupportedException {
                boolean implicit = handler instanceof HandlerMethod m
                        && IMPLICIT_HANDLER.equals(m.getBeanType().getName());
                if (implicit || rejectedByStaticFiles(request)) {
                    // GlobalExceptionHandler 가 다른 405 와 같은 { success, data, error } 로 낸다
                    throw new HttpRequestMethodNotSupportedException(request.getMethod());
                }
                return true;
            }
        });
    }

    /**
     * 정적 파일({@code /media} · {@code /web})은 Starlette {@code StaticFiles} 처럼 파일이 있든 없든 GET · HEAD 만 받는다.
     * Spring 은 OPTIONS 에 200, 없는 파일의 다른 메서드에 404 를 낸다. Boot 의 처리기({@code /**} · {@code /webjars/**})는
     * 건드리지 않는다 — 없는 경로는 404 그대로다.
     */
    private static boolean rejectedByStaticFiles(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern != null
                && STATIC_FILE_PATTERNS.contains(pattern.toString())
                && !HttpMethod.GET.matches(request.getMethod())
                && !HttpMethod.HEAD.matches(request.getMethod());
    }
}
