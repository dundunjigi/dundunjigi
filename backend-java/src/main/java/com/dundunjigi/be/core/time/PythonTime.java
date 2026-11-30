package com.dundunjigi.be.core.time;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Python 이 내는 시각 문자열과 글자 단위로 같게 만든다. 마이크로초가 0 이면 생략, 아니면 6자리 (isoformat 규칙). */
public final class PythonTime {
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter BASE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private PythonTime() {}

    /** backend/app/schemas/base.py::KstDatetime — astimezone(KST).isoformat(). */
    public static String kstIso(OffsetDateTime value) {
        return iso(value.atZoneSameInstant(KST).toOffsetDateTime(), false);
    }

    /** pydantic v2 기본 datetime JSON — 오프셋 0 이면 Z. */
    public static String pydanticIso(OffsetDateTime value) {
        return iso(value, true);
    }

    private static String iso(OffsetDateTime t, boolean zForUtc) {
        int micros = t.getNano() / 1_000;
        String frac = micros == 0 ? "" : String.format(Locale.ROOT, ".%06d", micros);
        String offset;
        if (t.getOffset().equals(ZoneOffset.UTC)) {
            offset = zForUtc ? "Z" : "+00:00";
        } else {
            offset = t.getOffset().getId();
        }
        return BASE.format(t) + frac + offset;
    }
}
