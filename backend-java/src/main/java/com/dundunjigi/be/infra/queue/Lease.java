package com.dundunjigi.be.infra.queue;

import java.util.UUID;

/** 빌려 온 작업 하나. {@code token} 이 맞아야 완료 · 실패 · 반납이 행을 바꾼다. */
public record Lease(ClaimedTask task, UUID token) {}
