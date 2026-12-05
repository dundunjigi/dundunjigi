package com.dundunjigi.be.domain.medication;

import java.math.BigDecimal;

/**
 * 이력의 (약물, 용량) 한 줄. Python {@code crud.list_doses_desc} 의 튜플이다.
 *
 * @param drugName DB 에 저장된 값 그대로 ({@link DrugName#value()}). 비교만 하므로 열거형으로 바꾸지 않는다.
 */
public record PastDose(String drugName, BigDecimal doseMg) {}
