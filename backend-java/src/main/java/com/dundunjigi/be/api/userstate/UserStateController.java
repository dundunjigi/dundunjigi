package com.dundunjigi.be.api.userstate;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.service.userstate.UserStateCreateRequest;
import com.dundunjigi.be.service.userstate.UserStateService;
import com.dundunjigi.be.service.userstate.UserStateView;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 컨디션 기록 공개 API. 정본 backend/app/api/v1/endpoints/user_states.py. */
@RestController
@RequestMapping("/api/v1")
public class UserStateController {

    private final UserStateService states;

    public UserStateController(UserStateService states) {
        this.states = states;
    }

    /** 오늘 컨디션(체중 · 식욕 · 위장관 증상) 기록. 헤더(401)를 본문(422)보다 먼저 푼다 — Python 과 같은 순서. */
    @PostMapping("/user-states")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserStateView> create(@CurrentUserId UUID userId, @Valid @RequestBody UserStateCreateRequest body) {
        return ApiResponse.ok(states.create(userId, body));
    }

    /** 가장 최근 컨디션 기록. 기록이 하나도 없으면 404 가 아니라 200 + data: null. */
    @GetMapping("/user-states/latest")
    public ApiResponse<UserStateView> latest(@CurrentUserId UUID userId) {
        return ApiResponse.ok(states.latest(userId));
    }
}
