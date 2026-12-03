package com.dundunjigi.be.service.meal;

import java.util.UUID;

/** 없거나 · 남의 것이거나 · 삭제된 식사. 정본 Python {@code MealNotFoundError} — 셋을 구분하지 않는다(소유권 누출 방지). */
public class MealNotFoundException extends RuntimeException {
    public MealNotFoundException(UUID mealId) {
        super("meal " + mealId + " 를 찾을 수 없습니다.");
    }
}
