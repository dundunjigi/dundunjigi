package com.dundunjigi.be.service.meal;

/** 이 식사에 없는 항목. 남의 식사 항목도 여기로 온다. 정본 Python {@code MealItemNotFoundError}. */
public class MealItemNotFoundException extends RuntimeException {
    public MealItemNotFoundException(String message) {
        super(message);
    }
}
