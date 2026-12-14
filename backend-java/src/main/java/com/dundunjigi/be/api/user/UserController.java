package com.dundunjigi.be.api.user;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.ProfileCreated;
import com.dundunjigi.be.service.user.ProfileUpdateRequest;
import com.dundunjigi.be.service.user.UserProfile;
import com.dundunjigi.be.service.user.UserService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 사용자 프로필 공개 API. 정본 backend/app/api/v1/endpoints/users.py. */
@RestController
@RequestMapping("/api/v1")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    /** 프로필 최초 등록. 인증이 없는 지금은 이 호출이 곧 사용자 생성이다 — X-User-Id 를 쓰지 않는다. */
    @PostMapping("/users/profile")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProfileCreated> create(@Valid @RequestBody ProfileCreateRequest body) {
        return ApiResponse.ok(users.createProfile(body));
    }

    @GetMapping("/users/me")
    public ApiResponse<UserProfile> me(@CurrentUserId UUID userId) {
        return ApiResponse.ok(users.getMe(userId));
    }

    /** 헤더를 본문보다 먼저 푼다 — 헤더 없음 + 잘못된 값은 Python 처럼 401 (patch_invalid_value_with_bad_header). */
    @PatchMapping("/users/me")
    public ApiResponse<UserProfile> update(@CurrentUserId UUID userId, @Valid @RequestBody ProfileUpdateRequest body) {
        return ApiResponse.ok(users.updateMe(userId, body));
    }
}
