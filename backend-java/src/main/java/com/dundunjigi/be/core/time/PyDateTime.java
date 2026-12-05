package com.dundunjigi.be.core.time;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * {@link PythonIsoFormat#parse} 가 돌려주는 Python {@code datetime}.
 *
 * <p>Python 오프셋은 마이크로초까지 가질 수 있지만 {@link ZoneOffset} 은 초 단위다. 그래서 오프셋을 초 부분
 * ({@code offset}, 0 쪽으로 자름)과 나머지 마이크로초({@code offsetMicros}, 같은 부호)로 나눠 둔다.
 * 전체 오프셋 = {@code offset.getTotalSeconds() * 1_000_000 + offsetMicros}.
 *
 * @param local 벽시계 시각 (마이크로초 정밀도)
 * @param offset 오프셋의 초 부분. null 이면 naive (tzinfo 없음)
 * @param offsetMicros 오프셋의 초 미만 나머지 (-999999~999999). naive 면 0
 */
public record PyDateTime(LocalDateTime local, ZoneOffset offset, int offsetMicros) {

    /**
     * 같은 순간의 {@link OffsetDateTime}. 오프셋에 초 미만이 있으면 벽시계를 그만큼 옮겨 순간을 지킨다
     * (OffsetDateTime 은 초 미만 오프셋을 못 담는다). naive 면 {@link IllegalStateException}.
     */
    public OffsetDateTime toOffsetDateTime() {
        if (offset == null) {
            throw new IllegalStateException("naive datetime 은 순간이 정해지지 않는다");
        }
        return OffsetDateTime.of(local.minusNanos(offsetMicros * 1_000L), offset);
    }

    /** Python {@code datetime.isoformat()}. */
    public String isoformat() {
        return PythonIsoFormat.isoformat(local,
                offset == null ? null : offset.getTotalSeconds() * 1_000_000L + offsetMicros);
    }
}
