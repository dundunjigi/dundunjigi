package com.dundunjigi.be.service.nutrition;

/** 공공 DB 에 없는 food_ref id 를 가리킬 때. 정본 Python {@code FoodRefNotFoundError}. */
public class FoodRefNotFoundException extends RuntimeException {
    public FoodRefNotFoundException(String message) {
        super(message);
    }
}
