package com.dundunjigi.be.service.user;

import com.dundunjigi.be.core.validation.CodePointLength;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * POST /users/profile 요청. 정본 backend/app/schemas/user.py::ProfileCreateRequest — 모르는 필드는 422
 * (spring.jackson fail-on-unknown-properties).
 *
 * @param baselineIntake 투약 전 평소 한 끼 열량(kcal). Quantity 감소폭의 분모 (D7).
 */
public record ProfileCreateRequest(
        @NotNull @CodePointLength(min = 1, max = 64) String nickname,
        @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("300") BigDecimal heightCm,
        @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("500") BigDecimal weightKg,
        @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("10000") BigDecimal baselineIntake) {}
