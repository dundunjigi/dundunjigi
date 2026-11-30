package com.dundunjigi.be.core.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 문자열 길이를 코드포인트로 센다. Python len() 과 같다 — Java length() 는 이모지를 2로 센다. */
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = CodePointLengthValidator.class)
public @interface CodePointLength {
    int min() default 0;

    int max() default Integer.MAX_VALUE;

    String message() default "length";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
