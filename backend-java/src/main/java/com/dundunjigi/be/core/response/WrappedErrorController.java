package com.dundunjigi.be.core.response;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 컨트롤러 밖에서 난 오류(필터 예외 · {@code sendError})도 {@code { success, data, error }} 로 낸다.
 *
 * <p>Boot 기본 {@code BasicErrorController} 는 래퍼 없는 {@code {timestamp, status, error, path}} 를 낸다.
 * 이 빈이 있으면 Boot 가 기본 컨트롤러를 만들지 않는다. 컨트롤러 안의 예외는 여기 오기 전에
 * {@link GlobalExceptionHandler} 가 처리한다 — 이 클래스는 그 바깥을 받친다.
 *
 * <p>{@code /error} 를 직접 부르면(오류 정보가 없으면) Python 처럼 없는 경로 404 다.
 */
@RestController
public class WrappedErrorController implements ErrorController {

    private static final Logger log = LoggerFactory.getLogger(WrappedErrorController.class);

    @RequestMapping("${server.error.path:/error}")
    ResponseEntity<ApiResponse<Void>> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        if (!(code instanceof Integer status)) {
            return GlobalExceptionHandler.fromStatus(404, null);
        }
        if (status >= 500) {
            if (request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable e) {
                // 메시지는 남기지 않는다 — GlobalExceptionHandler 와 같은 규칙
                Object uri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
                log.error(GlobalExceptionHandler.describeUnhandled(GlobalExceptionHandler.loggablePath(String.valueOf(uri)), e));
            }
            return GlobalExceptionHandler.internalError(status);
        }
        return GlobalExceptionHandler.fromStatus(status, null);
    }
}
