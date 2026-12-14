package com.dundunjigi.be.service.user;

import com.dundunjigi.be.core.validation.CodePointLength;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.math.BigDecimal;

/** PATCH /users/me 요청. 준 필드만 바꾼다 — null 은 "안 줌" (Python 도 명시적 null 과 생략을 같게 본다). */
public record ProfileUpdateRequest(
        @CodePointLength(min = 1, max = 64) String nickname,
        @DecimalMin(value = "0", inclusive = false) @DecimalMax("300") BigDecimal heightCm,
        @DecimalMin(value = "0", inclusive = false) @DecimalMax("500") BigDecimal weightKg,
        @DecimalMin(value = "0", inclusive = false) @DecimalMax("10000") BigDecimal baselineIntake) {}
