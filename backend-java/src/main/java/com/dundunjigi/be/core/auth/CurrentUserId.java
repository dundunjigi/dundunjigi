package com.dundunjigi.be.core.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 요청한 사용자의 id. 지금은 X-User-Id 헤더를 그대로 믿는다 — <b>인증이 아니다.</b>
 *
 * <p>JWT 가 붙으면 {@link CurrentUserIdResolver} 본문만 바뀐다. {@code POST /users/profile} 은 이걸 쓰지 않는다
 * (프로필 생성이 곧 유저 생성이다) — 그 엔드포인트는 JWT 때 함께 바뀐다.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface CurrentUserId {}
