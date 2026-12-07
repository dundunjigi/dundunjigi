package com.dundunjigi.be.service.meal;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * 수정 요청 한 건 + api 가 미리 풀어 둔 값. 정본 Python {@code ResolvedItemUpdate}. {@code amountG} 는 to_grams,
 * {@code foodRefId} 는 공공 DB 이름 매칭 결과다 — 서비스끼리 부르지 않으므로 호출부가 채운다.
 */
public record ResolvedItemUpdate(UUID itemId, String displayName, BigDecimal amount, String unit,
                                 BigDecimal amountG, String foodRefId) {}
