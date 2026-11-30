package com.dundunjigi.be.domain;

/** PostgreSQL native ENUM {@code goal_status}. 값은 상수 이름과 같다. 값 추가는 Alembic 마이그레이션이 먼저다. */
public enum GoalStatus {
    ACTIVE,
    COMPLETED,
    CANCELLED,
}
