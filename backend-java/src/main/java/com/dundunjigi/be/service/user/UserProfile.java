package com.dundunjigi.be.service.user;

import java.util.UUID;

/** GET · PATCH /users/me 응답. 숫자는 float 로 나간다 — Python 이 Decimal 을 float 로 바꿔 내보낸다(174 → 174.0). */
public record UserProfile(UUID userId, String nickname, Double heightCm, Double weightKg,
                          double baselineIntake, OnboardingStatus onboardingStatus) {}
