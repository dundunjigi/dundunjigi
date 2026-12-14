package com.dundunjigi.be.service.user;

import java.util.UUID;

/**
 * POST /users/profile 201 응답. {@link UserProfile} 에 생성 시각이 하나 더 붙는다.
 *
 * @param createdAt pydantic 기본 datetime JSON (UTC 면 Z) — KstDatetime 이 아니다
 */
public record ProfileCreated(UUID userId, String nickname, Double heightCm, Double weightKg,
                             double baselineIntake, OnboardingStatus onboardingStatus, String createdAt) {}
