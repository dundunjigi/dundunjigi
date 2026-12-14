package com.dundunjigi.be.service.meal;

/** 지금 상태로는 음식을 고칠 수 없는 식사. 정본 Python {@code MealNotEditableError}. */
public class MealNotEditableException extends RuntimeException {
    public MealNotEditableException(String message) {
        super(message);
    }
}
