package com.dundunjigi.be.domain.meal;

/** 양을 비교 가능한 하나의 값으로 만든 것. Python {@code _amount_key} 의 튜플 — {@code equals} 로 비교한다. */
public record AmountKey(String kind, String value, String unit) {}
