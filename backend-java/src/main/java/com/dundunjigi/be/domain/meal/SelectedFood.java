package com.dundunjigi.be.domain.meal;

import java.math.BigDecimal;

/** 검색 탭에서 사용자가 고른 공공 DB 음식 하나. Python {@code services.meal.SelectedFood}. {@code displayName} 은 공공 DB 이름이다. */
public record SelectedFood(String foodRefId, String displayName, BigDecimal amount, String unit) {}
