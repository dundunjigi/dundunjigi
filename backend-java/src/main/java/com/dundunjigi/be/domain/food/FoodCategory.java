package com.dundunjigi.be.domain.food;

/** {@code food_category} native enum. Python 대응 backend/app/models/enums.py. */
public enum FoodCategory {
    /** 가공식품. */
    PROCESSED,
    /** 일반음식. 후보 정렬에서 먼저 온다. */
    GENERAL,
}
