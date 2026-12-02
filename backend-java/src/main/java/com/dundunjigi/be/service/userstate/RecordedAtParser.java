package com.dundunjigi.be.service.userstate;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.PydanticInt;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * pydantic v2 AwareDatetime(lax) 처럼 읽는다 — 규칙은 UserStatesContractTest 로 Python 과 맞췄다.
 *
 * <ul>
 *   <li>null → 없음 (서버 now 를 쓴다)
 *   <li>ISO 8601 문자열: 날짜 + 'T' · 't' · ' ' + hh:mm[:ss[(.|,)소수]] + Z · z · ±hh:mm · ±hhmm (±23:59 까지).
 *       소수는 마이크로초(6자리)까지 남기고 버린다. 시간대가 없으면 거부 — KST/UTC 를 추측하지 않는다.
 *   <li>숫자 · 숫자 문자열: Unix 초 (절댓값이 2×10¹⁰ 을 넘으면 밀리초) → UTC
 * </ul>
 * 미래(서버 now + 1분 초과)면 거부한다.
 */
public final class RecordedAtParser {

    /** 단말 시계가 서버보다 조금 빠른 경우를 흡수한다 (D6). */
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(1);

    private static final Pattern ISO = Pattern.compile(
            "^(\\d{4})-(\\d{2})-(\\d{2})[Tt ](\\d{2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d+))?)?"
                    + "([Zz]|[+-]\\d{2}:?\\d{2})?$");
    private static final Pattern EPOCH = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)$"); // "1763596800." · ".5" 도 받는다 (Python)
    /** speedate: 이보다 크면 초가 아니라 밀리초로 본다. */
    private static final BigDecimal MS_THRESHOLD = new BigDecimal("2e10");

    private RecordedAtParser() {}

    public static OffsetDateTime parse(JsonNode node, Clock clock) {
        if (node == null || node.isNull()) {
            return null;
        }
        OffsetDateTime t;
        if (node.isNumber()) {
            if (PydanticInt.isNonFinite(node)) { // 1e400 → Infinity. decimalValue() 가 던져 500 이 되지 않게
                throw new RequestValidationError("recordedAt", "finite");
            }
            t = fromEpoch(node.decimalValue());
        } else if (node.isString()) {
            t = fromString(node.asString());
        } else {
            throw new RequestValidationError("recordedAt", "type");
        }
        // UTC 로 1년 이전(예: 0001-01-01T00:00+09:00)은 저장 · KST 변환이 깨진다. Python 은 여기서 500 이 나는데
        // (astimezone OverflowError) 처리되지 않은 오류를 따라 하지 않고 422 로 막는다 — 의도된 차이 (보고서 참고).
        if (t.getYear() < 1) {
            throw new RequestValidationError("recordedAt", "range");
        }
        if (t.isAfter(OffsetDateTime.now(clock).plus(FUTURE_TOLERANCE))) {
            throw new RequestValidationError("recordedAt", "future");
        }
        return t;
    }

    private static OffsetDateTime fromString(String s) {
        if (EPOCH.matcher(s).matches()) {
            return fromEpoch(new BigDecimal(s));
        }
        Matcher m = ISO.matcher(s);
        if (!m.matches()) {
            throw new RequestValidationError("recordedAt", "format");
        }
        if (m.group(8) == null) {
            throw new RequestValidationError("recordedAt", "timezone");
        }
        try {
            if (num(m, 1) < 1) { // Python datetime 은 1년부터 — 쓴 연도로 본다 (UTC 로 바꾼 연도가 아니라)
                throw new RequestValidationError("recordedAt", "format");
            }
            LocalDate date = LocalDate.of(num(m, 1), num(m, 2), num(m, 3));
            int nanos = 0;
            if (m.group(7) != null) {
                String frac = (m.group(7) + "000000").substring(0, 6); // 마이크로초 아래는 버린다
                nanos = Integer.parseInt(frac) * 1_000;
            }
            LocalTime time = LocalTime.of(num(m, 4), num(m, 5), m.group(6) == null ? 0 : num(m, 6), nanos);
            // 오프셋은 ±23:59 까지 받는다(Python). ZoneOffset 은 ±18:00 까지라 순간(UTC)으로 바꿔 돌려준다 — 저장은 timestamptz.
            long epoch = LocalDateTime.of(date, time).toEpochSecond(ZoneOffset.UTC) - offsetSeconds(m.group(8));
            return Instant.ofEpochSecond(epoch, nanos).atOffset(ZoneOffset.UTC);
        } catch (DateTimeException e) {
            throw new RequestValidationError("recordedAt", "format");
        }
    }

    private static OffsetDateTime fromEpoch(BigDecimal value) {
        BigDecimal seconds = value.abs().compareTo(MS_THRESHOLD) > 0 ? value.movePointLeft(3) : value;
        BigDecimal micros = seconds.movePointRight(6).setScale(0, RoundingMode.HALF_EVEN);
        try {
            long whole = micros.divideToIntegralValue(BigDecimal.valueOf(1_000_000)).longValueExact();
            long rest = micros.subtract(BigDecimal.valueOf(whole).movePointRight(6)).longValueExact();
            return Instant.ofEpochSecond(whole, rest * 1_000).atOffset(ZoneOffset.UTC);
        } catch (ArithmeticException | DateTimeException e) {
            throw new RequestValidationError("recordedAt", "format");
        }
    }

    private static int offsetSeconds(String o) {
        if (o.equalsIgnoreCase("Z")) {
            return 0;
        }
        String digits = o.replace(":", "");
        int sign = digits.charAt(0) == '-' ? -1 : 1;
        int hours = Integer.parseInt(digits.substring(1, 3));
        int minutes = Integer.parseInt(digits.substring(3, 5));
        if (hours > 23 || minutes > 59) {
            throw new DateTimeException("offset out of range");
        }
        return sign * (hours * 3600 + minutes * 60);
    }

    private static int num(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }
}
