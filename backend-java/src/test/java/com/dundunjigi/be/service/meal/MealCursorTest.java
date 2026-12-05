package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** services.meal.encode_cursor · decode_cursor. Python 과의 전수 대조는 {@link MealCursorParityTest}. */
class MealCursorTest {

    private static final UUID ID = UUID.fromString("0f8e2c1a-3b4d-4e5f-8a9b-0c1d2e3f4a5b");

    static String b64(String raw) {
        return Base64.getUrlEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void roundTrip() {
        OffsetDateTime at = OffsetDateTime.of(2026, 9, 23, 3, 30, 0, 123_456_000, ZoneOffset.UTC);
        MealCursor.Cursor c = MealCursor.decode(MealCursor.encode(at, ID));
        assertThat(c.eatenAt().toOffsetDateTime()).isEqualTo(at);
        assertThat(c.id()).isEqualTo(ID);
    }

    @Test
    void encodeWritesUtcLikePsycopg() {
        // DB 에서 읽은 값이 다른 오프셋이어도 UTC(+00:00)로 쓴다 — psycopg 가 세션 TimeZone(UTC)으로 돌려준다
        OffsetDateTime kst = OffsetDateTime.of(2026, 9, 23, 12, 30, 0, 0, ZoneOffset.ofHours(9));
        // Python: base64.urlsafe_b64encode(f"{datetime(2026,9,23,3,30,tzinfo=timezone.utc).isoformat()}|{id}")
        assertThat(MealCursor.encode(kst, ID))
                .isEqualTo(b64("2026-09-23T03:30:00+00:00|0f8e2c1a-3b4d-4e5f-8a9b-0c1d2e3f4a5b"));
    }

    @Test
    void decodesCursorMadeByPython() {
        // Python 3.12: encode_cursor(datetime(2026,9,23,3,30,0,123456,tzinfo=timezone.utc), UUID(...))
        MealCursor.Cursor c = MealCursor.decode(
                "MjAyNi0wOS0yM1QwMzozMDowMC4xMjM0NTYrMDA6MDB8MGY4ZTJjMWEtM2I0ZC00ZTVmLThhOWItMGMxZDJlM2Y0YTVi");
        assertThat(c.eatenAt().toOffsetDateTime())
                .isEqualTo(OffsetDateTime.of(2026, 9, 23, 3, 30, 0, 123_456_000, ZoneOffset.UTC));
        assertThat(c.id()).isEqualTo(ID);
    }

    @Test
    void acceptsNaiveTime() {
        // Python datetime.fromisoformat 은 naive 도 받는다
        MealCursor.Cursor c = MealCursor.decode(b64("2026-09-23T03:30:00|" + ID));
        assertThat(c.eatenAt().offset()).isNull();
        assertThat(c.eatenAt().local()).isEqualTo(LocalDateTime.of(2026, 9, 23, 3, 30));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "!!!", // base64 글자가 하나도 없다 → 빈 바이트 → | 없음
            "YQ", // 패딩 오류 (Incorrect padding)
            "Y", // Invalid base64-encoded string
            "MjAyNi0wOS0yM1QwMzozMDowMA==", // "2026-09-23T03:30:00" — | 없음
            "YXx8Yg==", // "a||b" — | 두 개
            "Z2FyYmFnZXwwZjhlMmMxYS0zYjRkLTRlNWYtOGE5Yi0wYzFkMmUzZjRhNWI=", // "garbage|<uuid>"
            "MjAyNi0wOS0yM1QwMzozMDowMHxub3QtYS11dWlk", // "2026-09-23T03:30:00|not-a-uuid"
            "_3xh", // 0xff '|' 'a' — UTF-8 아님
    })
    void rejectsMalformed(String cursor) {
        assertThatThrownBy(() -> MealCursor.decode(cursor))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("잘못된 cursor 입니다.");
    }
}
