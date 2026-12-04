package com.dundunjigi.be.core.response;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.apache.catalina.connector.ClientAbortException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.UriUtils;

/**
 * 예외 → {@code { success, data, error }} 변환. Python {@code backend/app/core/response.py} 와 같은 규칙.
 *
 * <p>INTERNAL_ERROR 는 5xx 전용이다. 모르는 4xx 는 BAD_REQUEST 다 — VALIDATION_ERROR 로 뭉뚱그리면 FE 가
 * "입력값을 고치라" 화면을 잘못 띄운다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** status 만 있는 예외에 code 를 채우는 표. 여기 없는 4xx 는 BAD_REQUEST, 5xx 는 INTERNAL_ERROR. */
    private static final Map<Integer, ErrorCode> STATUS_TO_CODE = Map.of(
            401, ErrorCode.UNAUTHORIZED,
            403, ErrorCode.FORBIDDEN,
            404, ErrorCode.NOT_FOUND,
            409, ErrorCode.CONFLICT,
            422, ErrorCode.VALIDATION_ERROR);

    @ExceptionHandler(ApiError.class)
    ResponseEntity<ApiResponse<Void>> handleApiError(ApiError e) {
        return error(e.code(), e.getMessage(), e.httpStatus());
    }

    @ExceptionHandler({
        MethodArgumentNotValidException.class,
        HandlerMethodValidationException.class,
        HttpMessageNotReadableException.class,
        HttpMediaTypeNotSupportedException.class,
        RequestValidationError.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class,
        MissingRequestHeaderException.class,
    })
    ResponseEntity<ApiResponse<Void>> handleValidation(Exception e, HttpServletRequest request) {
        // 사용자가 보낸 값(체중 · 키 등 민감 건강정보)을 남기지 않는다. 예외 메시지에도 값이 섞이므로
        // 경로 · 예외 종류 · 필드 이름 · 오류 종류만 찍는다.
        log.warn("요청 검증 실패: path={} kind={} fields={}",
                loggablePath(request), e.getClass().getSimpleName(), fieldErrors(e));
        return error(ErrorCode.VALIDATION_ERROR, "요청 형식이 올바르지 않습니다.", 422);
    }

    /**
     * 요청 전체가 {@code spring.servlet.multipart.max-request-size} 를 넘었다. Python(Starlette)은 본문 크기를 막지 않고 읽은 뒤
     * 이미지 10MB 검사(422)에서 거절한다 — 같은 응답을 낸다. Caddy 가 12MB 에서 먼저 자르므로 운영에서는 닿지 않는다.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiResponse<Void>> handleUploadTooLarge(MaxUploadSizeExceededException e,
                                                           HttpServletRequest request) {
        log.warn("업로드 크기 초과: path={}", loggablePath(request));
        return error(ErrorCode.VALIDATION_ERROR, "이미지 파일은 10MB 를 넘을 수 없습니다.", 422);
    }

    /**
     * 깨진 multipart. Starlette 는 {@code MultiPartException} 을 {@code HTTPException(400, detail)} 로 바꾼다 → BAD_REQUEST.
     * Content-Type 에 boundary 가 없으면 Starlette 와 같은 메시지, 그 밖의 파싱 실패는 python-multipart 오류의 메시지다.
     */
    @ExceptionHandler(MultipartException.class)
    ResponseEntity<ApiResponse<Void>> handleMultipart(MultipartException e, HttpServletRequest request) {
        log.warn("multipart 파싱 실패: path={} causes={}", loggablePath(request), causeChain(e));
        String message = hasBoundary(request.getHeader("Content-Type"))
                ? "Invalid multipart data."
                : "Missing boundary in multipart.";
        return error(ErrorCode.BAD_REQUEST, message, 400);
    }

    private static boolean hasBoundary(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            if (MediaType.parseMediaType(contentType).getParameter("boundary") != null) {
                return true;
            }
        } catch (InvalidMediaTypeException e) {
            // Spring 은 값 없는 매개변수를 거절할 수 있다.
        }
        // python-multipart 는 값이 빈 boundary 도 지정된 매개변수로 읽는다.
        return java.util.regex.Pattern.compile("(?i);\\s*boundary\\s*=\\s*(?:;|$)").matcher(contentType).find();
    }

    /**
     * 받는 쪽이 전송 도중에 끊었다(화면 이탈 · 새로고침 · 시간 초과). 서버 오류가 아니고 응답을 쓸 곳도 없다 — Python 처럼
     * 조용히 넘긴다.
     */
    @ExceptionHandler(ClientAbortException.class)
    void handleClientAbort(HttpServletRequest request) {
        log.debug("클라이언트가 전송 중에 끊었다: path={}", loggablePath(request));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handleOther(Exception e, HttpServletRequest request) {
        if (e instanceof ErrorResponse framework) {
            return fromStatus(framework.getStatusCode().value(), e);
        }
        log.error(describeUnhandled(loggablePath(request), e));
        return internalError(500);
    }

    private static final String MEDIA_PATTERN = "/media/**";

    /** 사진 경로는 이미지 키라 로그에 남기지 않는다. 클라이언트가 끊긴 전송 실패도 여기로 온다. */
    static String loggablePath(HttpServletRequest request) {
        return MEDIA_PATTERN.equals(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
                ? MEDIA_PATTERN
                : loggablePath(request.getRequestURI());
    }

    /**
     * 원문 URI 만 아는 곳({@link WrappedErrorController})용. {@code /%6Dedia} · {@code /./media} · {@code /media;x} 도
     * 사진으로 나가므로 원문과 함께 풀어 정리한 경로도 본다.
     */
    static String loggablePath(String uri) {
        boolean media = uri.replaceAll("^/+", "/").startsWith("/media/") || normalized(uri).startsWith("/media/");
        return media ? MEDIA_PATTERN : uri;
    }

    /** 경로 매개변수({@code ;…})를 떼고, 퍼센트 인코딩을 풀고, {@code .} · {@code ..} · 겹친 {@code /} 를 정리한다. */
    private static String normalized(String uri) {
        Deque<String> segments = new ArrayDeque<>();
        for (String raw : uri.split("/")) {
            for (String segment : decoded(raw.replaceFirst(";.*", "")).split("/")) {
                if (segment.equals("..")) {
                    segments.pollLast();
                } else if (!segment.isEmpty() && !segment.equals(".")) {
                    segments.addLast(segment);
                }
            }
        }
        return "/" + String.join("/", segments);
    }

    /** 잘못된 인코딩은 그대로 둔다 — 로그를 남기다 예외를 내지 않는다. */
    private static String decoded(String segment) {
        try {
            return UriUtils.decode(segment, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return segment;
        }
    }

    /** 처리되지 않은 예외의 응답. 메시지에 내부 정보를 싣지 않는다. */
    static ResponseEntity<ApiResponse<Void>> internalError(int status) {
        return error(ErrorCode.INTERNAL_ERROR, "서버 오류가 발생했습니다.", status);
    }

    /**
     * 예외 메시지와 throwable 은 로그에 넘기지 않는다. JDBC · Hibernate · Jackson 메시지에 요청 값
     * (Key (col)=(value), 바인딩 파라미터 등)이 섞이기 때문이다. 경로 · cause 체인의 클래스 이름 ·
     * 루트 예외의 상위 스택 프레임만 남긴다.
     */
    static String describeUnhandled(String path, Throwable e) {
        StringBuilder chain = new StringBuilder();
        Throwable root = e;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (chain.length() > 0) {
                chain.append(" <- ");
            }
            chain.append(t.getClass().getName());
            root = t;
            if (t.getCause() == t) {
                break;
            }
        }
        List<String> frames = java.util.Arrays.stream(root.getStackTrace())
                .limit(5)
                .map(StackTraceElement::toString)
                .toList();
        return "처리되지 않은 예외: path=" + path + " causes=" + chain + " frames=" + frames;
    }

    /** cause 체인의 클래스 이름만 ({@code A <- B}). 메시지는 남기지 않는다 — 요청 값이 섞인다. */
    private static String causeChain(Throwable e) {
        StringBuilder chain = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (chain.length() > 0) {
                chain.append(" <- ");
            }
            chain.append(t.getClass().getName());
            if (t.getCause() == t) {
                break;
            }
        }
        return chain.toString();
    }

    /** status 만 아는 오류의 응답. {@link WrappedErrorController} 도 쓴다. {@code e} 는 null 일 수 있다. */
    static ResponseEntity<ApiResponse<Void>> fromStatus(int status, Exception e) {
        ErrorCode code = status >= 500
                ? ErrorCode.INTERNAL_ERROR
                : STATUS_TO_CODE.getOrDefault(status, ErrorCode.BAD_REQUEST);
        return error(code, messageOf(status, e), status);
    }

    private static String messageOf(int status, Exception e) {
        if (e instanceof ResponseStatusException rse && rse.getReason() != null && !rse.getReason().isBlank()) {
            return rse.getReason();
        }
        HttpStatus known = HttpStatus.resolve(status);
        return known != null ? known.getReasonPhrase() : "요청 처리 중 오류가 발생했습니다.";
    }

    private static List<String> fieldErrors(Exception e) {
        if (e instanceof RequestValidationError custom) {
            return List.of(custom.field() + ":" + custom.kind());
        }
        if (e instanceof MethodArgumentNotValidException invalid) {
            return invalid.getBindingResult().getFieldErrors().stream()
                    .map(fe -> fe.getField() + ":" + fe.getCode())
                    .toList();
        }
        if (e instanceof MissingServletRequestParameterException missing) {
            return List.of(missing.getParameterName() + ":missing");
        }
        if (e instanceof MissingRequestHeaderException missing) {
            return List.of(missing.getHeaderName() + ":missing");
        }
        if (e instanceof MethodArgumentTypeMismatchException mismatch) {
            return List.of(mismatch.getName() + ":type");
        }
        return List.of();
    }

    private static ResponseEntity<ApiResponse<Void>> error(ErrorCode code, String message, int status) {
        return ResponseEntity.status(status).body(ApiResponse.failure(code, message));
    }
}
