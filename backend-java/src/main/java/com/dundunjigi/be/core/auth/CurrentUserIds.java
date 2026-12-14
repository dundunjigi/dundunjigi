package com.dundunjigi.be.core.auth;

import com.dundunjigi.be.core.config.AppProperties;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * X-User-Id → 사용자 id. Python {@code core/deps.py::get_current_user_id} — <b>인증이 아니다.</b>
 *
 * <p>보통은 {@code @CurrentUserId} 인자({@link CurrentUserIdResolver})로 쓴다. 본문 검증(422)을 헤더(401)보다 먼저 봐야 하는
 * 경로({@code POST /meals} — Python 의 {@code Depends} 순서)는 컨트롤러가 본문을 읽은 뒤 이걸 직접 부른다.
 */
@Component
public class CurrentUserIds {

    static final String HEADER = "X-User-Id";

    private final AppProperties app;

    public CurrentUserIds(AppProperties app) {
        this.app = app;
    }

    public UUID resolve(HttpServletRequest request) {
        if (app.isProduction()) {
            // 타인의 UUID 로 민감 건강정보를 읽고 쓸 수 있다. 조용히 동작하느니 명확히 죽는다 → 500.
            throw new IllegalStateException(
                    "APP_ENV=production 에서 X-User-Id 인증 이음새를 쓸 수 없습니다. "
                            + "JWT 가 병합되기 전까지 공개 API 를 production 에 배포하지 마세요.");
        }
        String raw = request.getHeader(HEADER);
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
