package com.dundunjigi.be.service.meal;

import com.dundunjigi.be.core.auth.PythonUuid;
import com.dundunjigi.be.core.codec.PythonBase64;
import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonIsoFormat;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * 목록 커서. 정본 backend/app/services/meal.py — {@code encode_cursor} · {@code decode_cursor}
 * ({@code MealCursorParityTest} 가 실제 Python 함수와 대조한다).
 *
 * <p>원문은 {@code f"{eaten_at.isoformat()}|{id}"} 를 urlsafe base64 로 감싼 것이다.
 */
public final class MealCursor {

    static final String INVALID = "잘못된 cursor 입니다.";

    /** {@code eatenAt} 은 naive 일 수 있다 (Python {@code datetime.fromisoformat} 이 받는다). */
    public record Cursor(PyDateTime eatenAt, UUID id) {}

    private MealCursor() {}

    /**
     * encode_cursor. {@code eatenAt} 은 DB 에서 읽은 값이다 — Python 은 psycopg 가 세션 TimeZone(테스트 · 운영 Postgres 기본
     * UTC)으로 돌려준 값을 쓰므로 UTC({@code +00:00})로 맞춰 쓴다.
     */
    public static String encode(OffsetDateTime eatenAt, UUID id) {
        String raw = PythonIsoFormat.isoformat(eatenAt.withOffsetSameInstant(ZoneOffset.UTC)) + "|" + id;
        return PythonBase64.urlsafeEncode(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * decode_cursor — base64(비엄격) → UTF-8(엄격) → {@code split("|")} 가 정확히 둘 → {@code datetime.fromisoformat} →
     * {@code uuid.UUID}. 어디서 실패하든 {@link IllegalArgumentException}({@value #INVALID}) 하나다 (Python 은 모두
     * ValueError 로 잡는다).
     */
    public static Cursor decode(String cursor) {
        byte[] bytes = PythonBase64.urlsafeDecode(cursor).orElseThrow(MealCursor::invalid);
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw invalid();
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length != 2) {
            throw invalid();
        }
        PyDateTime eatenAt = PythonIsoFormat.parse(parts[0]).orElseThrow(MealCursor::invalid);
        UUID id;
        try {
            id = PythonUuid.parse(parts[1]);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        return new Cursor(eatenAt, id);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException(INVALID);
    }
}
