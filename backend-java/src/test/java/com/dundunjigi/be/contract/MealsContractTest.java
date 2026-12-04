package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.contract.Exchange.Response;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * POST /meals · GET /meals — Python {@code test_meals_api.py} · {@code test_meals_create_from_foods_api.py} ·
 * {@code test_meals_create_parsing.py} · {@code test_meals_skipped_api.py} 사례와 경계값을 양쪽에 보내 비교한다.
 *
 * <p>쓰기 뒤에는 응답만이 아니라 저장된 행도 비교한다 ({@link #sameRows}). 사진은 양쪽 다 로컬 디스크에 저장한다
 * (Java 는 임시 디렉터리 — {@link ContractTest}). 분석 작업(meal.analyze)은 양쪽 모두 큐에만 들어간다 — 이 테스트에는
 * 워커가 없다(Java 워커는 {@code worker} 프로파일에서만 뜨고, Python 컨테이너는 uvicorn 만 돈다).
 */
class MealsContractTest extends MealContractBase {

    // ── multipart (사진) ───────────────────────────────────

    static Multipart.Builder form(String mealType, String eatenAt) {
        Multipart.Builder b = Multipart.builder();
        if (mealType != null) {
            b.field("mealType", mealType);
        }
        if (eatenAt != null) {
            b.field("eatenAt", eatenAt);
        }
        return b;
    }

    static Multipart photo(String filename, String type, byte[] data) {
        return form("LUNCH", EATEN_AT).file("image", filename, type, data).build();
    }

    @Test
    void photo_jpeg_png_webp_are_202_and_listed_with_thumbnails() {
        Vars v = medicated();
        send(v, form("BREAKFAST", "2026-10-24T08:00:00+09:00").field("satietyBeforePct", "30")
                .file("image", "lunch.jpg", "image/jpeg", JPEG).build());
        send(v, form("LUNCH", "2026-10-24T12:30:00+09:00").file("image", "a.png", "image/png", PNG).build());
        send(v, form("DINNER", "2026-10-24T19:00:00+09:00").file("image", "b.webp", "image/webp", WEBP).build());
        both("GET", MEALS, as("user"), null, v);
        sameRows(v);
    }

    @Test
    void photo_filename_suffix_becomes_the_key_suffix() {
        Vars v = user();
        send(v, form("LUNCH", "2026-10-24T08:00:00+09:00").file("image", "photo", "image/jpeg", JPEG).build());
        send(v, form("LUNCH", "2026-10-24T09:00:00+09:00").file("image", "a.PNG", "image/png", PNG).build());
        send(v, form("LUNCH", "2026-10-24T10:00:00+09:00").file("image", "dir/x.tar.gz", "image/jpeg", JPEG).build());
        send(v, form("LUNCH", "2026-10-24T11:00:00+09:00").file("image", ".hidden", "image/jpeg", JPEG).build());
        send(v, form("LUNCH", "2026-10-24T12:00:00+09:00").file("image", "", "image/jpeg", JPEG).build());
        both("GET", MEALS, as("user"), null, v);
        sameRows(v);
    }

    @Test
    void image_problems_are_422() {
        Vars v = user();
        send(v, form("LUNCH", EATEN_AT).build()); // image 없음
        send(v, form("LUNCH", EATEN_AT).field("image", "abc").build()); // 문자열 필드
        send(v, photo("a.gif", "image/gif", JPEG));
        send(v, photo("a.jpg", null, JPEG)); // Content-Type 줄 없음 — Starlette 는 None
        send(v, photo("a.jpg", "image/jpeg; charset=x", JPEG));
        send(v, photo("a.jpg", "IMAGE/JPEG", JPEG));
        send(v, photo("a.jpg", "image/jpeg", new byte[0]));
        send(v, photo("a.jpg", "image/jpeg", "GIF89a....".getBytes(StandardCharsets.US_ASCII)));
        send(v, photo("a.jpg", "image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8}));
        sameRows(v);
    }

    @Test
    void image_exactly_10mb_passes_and_one_byte_more_is_422() {
        Vars v = user();
        byte[] max = Arrays.copyOf(JPEG, 10 * 1024 * 1024);
        send(v, photo("a.jpg", "image/jpeg", max));
        send(v, photo("a.jpg", "image/jpeg", Arrays.copyOf(JPEG, 10 * 1024 * 1024 + 1)));
        sameRows(v);
    }

    /** 파일이 아닌 파트가 1MB 를 넘으면 Starlette 가 400 — Tomcat 의 폼 크기 한도(2MB 기본)가 먼저 끊으면 안 된다. */
    @Test
    void text_field_over_1mb() {
        Vars v = user();
        String big = "x".repeat(1024 * 1024 + 1);
        send(v, form("LUNCH", EATEN_AT).field("note", big).file("image", "a.jpg", "image/jpeg", JPEG).build());
        String bigger = "x".repeat(3 * 1024 * 1024);
        send(v, form("LUNCH", EATEN_AT).field("note", bigger).file("image", "a.jpg", "image/jpeg", JPEG).build());
        // 정확히 1MB 는 통과
        send(v, form("LUNCH", EATEN_AT).field("note", "x".repeat(1024 * 1024)).file("image", "a.jpg", "image/jpeg", JPEG)
                .build());
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<none>", "lunch", " LUNCH", "LUNCH ", "SNACK", ""})
    void photo_meal_type(String mealType) {
        Vars v = user();
        send(v, form("<none>".equals(mealType) ? null : mealType, EATEN_AT).file("image", "a.jpg", "image/jpeg", JPEG)
                .build());
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<none>", "2026-09-23", "2026-09-23T12:30:00", "2026-09-23T12:30:00Z",
        "2026-09-23T12:30:00+0900", "2026-09-23 12:30:00+09:00", "2026-09-23T12:30:00.123456789+09:00",
        "2026-W39-2T12:30+09:00", "x", "", "2026-09-23T24:00:00+09:00"})
    void photo_eaten_at(String eatenAt) {
        Vars v = user();
        send(v, form("LUNCH", "<none>".equals(eatenAt) ? null : eatenAt).file("image", "a.jpg", "image/jpeg", JPEG)
                .build());
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " 40 ", "4_0", "40.0", "-1", "101", "٤٠", "0", "100", "+5", "0x10", "1e2", " ", "abc"})
    void photo_satiety_before(String pct) {
        Vars v = user();
        send(v, form("LUNCH", EATEN_AT).field("satietyBeforePct", pct).file("image", "a.jpg", "image/jpeg", JPEG)
                .build());
        sameRows(v);
    }

    @Test
    void repeated_field_takes_the_last_value() {
        Vars v = user();
        send(v, Multipart.builder().field("mealType", "BREAKFAST").field("mealType", "DINNER")
                .field("eatenAt", EATEN_AT).field("satietyBeforePct", "200").field("satietyBeforePct", "20")
                .file("image", "a.jpg", "image/gif", JPEG).file("image", "b.png", "image/png", PNG).build());
        sameRows(v);
    }

    /** 검증 순서: 본문(422) 이 헤더(401) 보다 먼저다 — Python 시그니처의 Depends 순서. */
    @Test
    void body_error_comes_before_missing_header() {
        Multipart bad = form("LUNCH", EATEN_AT).build();
        both("POST", MEALS, Map.of("Content-Type", bad.contentType()), bad.body(), new Vars(), Set.of());
        Multipart good = photo("a.jpg", "image/jpeg", JPEG);
        both("POST", MEALS, Map.of("Content-Type", good.contentType()), good.body(), new Vars(), Set.of());
        both("POST", MEALS, Map.of("Content-Type", good.contentType(), "X-User-Id", "x"), good.body(), new Vars(), Set.of());
        both("POST", MEALS, Map.of("Content-Type", "application/json"), "{\"mealType\":\"x\"}");
        both("POST", MEALS, Map.of("Content-Type", "application/json"), foodsBody("[]", ""));
        both("POST", MEALS, Map.of("Content-Type", "application/json"),
                "{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + EATEN_AT + "\",\"skipped\":true}");
        both("POST", MEALS, Map.of("Content-Type", "text/plain"), "x");
    }

    /** 텍스트 필드 자리에 파일 — Python 은 repr(UploadFile) 을 메시지에 싣는다 (근사: 알려진 차이 후보). */
    @Test
    void file_in_a_text_field() {
        Vars v = user();
        Multipart m = Multipart.builder().file("mealType", "m.txt", "text/plain", "LUNCH".getBytes(StandardCharsets.UTF_8))
                .field("eatenAt", EATEN_AT).file("image", "a.jpg", "image/jpeg", JPEG).build();
        send(v, m);
        sameRows(v);
    }

    @Test
    void broken_multipart_bodies() {
        Vars v = user();
        // 경계 없는 multipart
        both("POST", MEALS, Map.of("Content-Type", "multipart/form-data", "X-User-Id", "{user}"),
                photo("a.jpg", "image/jpeg", JPEG).body(), v, Set.of());
        // 빈 본문
        both("POST", MEALS, multipart(photo("a.jpg", "image/jpeg", JPEG), "user"), new byte[0], v, Set.of());
        sameRows(v);
    }

    // ── JSON (고른 음식 · 식사 안 함) ───────────────────────

    Exchange post(Vars v, String body) {
        return both("POST", MEALS, json("user"), body, v);
    }

    @Test
    void selected_foods_become_a_review_required_meal_without_analysis() {
        Vars v = medicated();
        post(v, foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]", ",\"satietyBeforePct\":20"))
                .capture(v, "selected", "/data/mealId");
        post(v, foodsBody("2026-10-24T13:30:00+09:00", "[{\"food_ref_id\":\" MCT_SOUP \",\"amount\":\"250.555\",\"unit\":\"ml\"}]", ""));
        post(v, foodsBody("2026-10-24T14:30:00+09:00", "[{\"foodRefId\":\"MCT_NOSERV\",\"amount\":1e2,\"unit\":\"g\"}]", ",\"satietyBeforePct\":null"));
        // 양쪽은 서로 다른 UUID 를 생성한다. 표시 순서는 각 끼니의 항목 UUID 순서로 검증한다.
        String pointer = "/data/items/2/displayName";
        Exchange listed = get(v, MEALS, pointer);
        assertThat(listed.python().body().at(pointer).asText())
                .isEqualTo(pythonSide("selected displayName", v, side -> displayName(side.get("selected"))).asString());
        assertThat(listed.java().body().at(pointer).asText()).isEqualTo(displayName(v.java.get("selected")));
        sameRows(v);
    }

    private String displayName(String mealId) {
        return String.join(", ", jdbc.queryForList(
                "select display_name from meal_items where meal_id = ?::uuid order by id", String.class, mealId));
    }

    @Test
    void unknown_food_ref_ids_are_404_and_create_nothing() {
        Vars v = user();
        post(v, foodsBody("[{\"foodRefId\":\"NOPE_B\",\"amount\":1,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"NOPE_A\",\"amount\":1,\"unit\":\"g\"}]", ""));
        post(v, foodsBody("[{\"foodRefId\":\"NOPE_A\",\"amount\":1,\"unit\":\"g\"},"
                + "{\"foodRefId\":\"NOPE_A\",\"amount\":2,\"unit\":\"g\"}]", ""));
        sameRows(v);
    }

    @Test
    void skipped_meal_is_201_evaluated_with_feedback_task() {
        Vars v = medicated();
        post(v, "{\"mealType\":\"DINNER\",\"eatenAt\":\"" + EATEN_AT + "\",\"skipped\":true}");
        post(v, "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T13:00:00+09:00\",\"skipped\":true,\"items\":null,"
                + "\"satietyBeforePct\":null}");
        post(v, "{\"mealType\":\"BREAKFAST\",\"eatenAt\":\"2026-10-24T08:00:00+09:00\",\"skipped\":false,"
                + "\"items\":[{\"foodRefId\":\"MCT_BANANA\",\"amount\":1,\"unit\":\"g\"}]}");
        both("GET", MEALS, as("user"), null, v);
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{", "", " ", "[]", "\"x\"", "null", "1", "{} x", "{\"a\":1}{",
        "{\"rawText\":\"계란말이 120g\"}", "{\"rawText\":null,\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":\"true\"}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":1}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":null}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true,\"items\":[]}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true,\"satietyBeforePct\":\"\"}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true,\"satietyBeforePct\":0}",
        "{\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00\",\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\"}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"items\":null}",
        "{\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"items\":[]}",
        "{\"mealType\":1,\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":[1],\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":{\"a\":1},\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":\"한글'\\\"\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":\"\\u0000\\n\\t\\u00e9\\ud83d\\ude00\",\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":true,\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":1.5e300,\"eatenAt\":\"2026-10-24T12:30:00+09:00\",\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":1,\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":[\"x\"],\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":{\"a\":\"b\"},\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":true,\"skipped\":true}",
        "{\"mealType\":\"LUNCH\",\"eatenAt\":\"x'y\",\"skipped\":true}",
    })
    void json_shape_errors(String body) {
        Vars v = user();
        post(v, body);
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {"3.9", "true", "false", "[1]", "{}", "NaN", "\"NaN\"", "\"40\"", "\" 40 \"", "\"4_0\"",
        "\"40.0\"", "-1", "101", "100.99", "-0.5", "1e2", "\"\"", "\"٤٠\"", "12345678901234567890"})
    void json_satiety_before(String pct) {
        Vars v = user();
        post(v, foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"}]", ",\"satietyBeforePct\":" + pct));
        sameRows(v);
    }

    /** Python 은 int(inf) 의 OverflowError 로 500, Java 는 422 — 처리되지 않은 오류를 따라 하지 않는다 (알려진 차이). */
    @Test
    void satiety_before_infinity_is_a_known_difference() {
        Vars v = user();
        for (String pct : new String[] {"1e400", "-1e400", "Infinity", "-Infinity"}) {
            String body = foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"}]", ",\"satietyBeforePct\":" + pct);
            assertThat(python("POST", MEALS, json("user"), body, v).status()).as(pct).isEqualTo(500);
            Response jv = java("POST", MEALS, json("user"), body, v);
            assertThat(jv.status()).as(pct).isEqualTo(422);
            assertThat(jv.body().at("/error/message").asString()).isEqualTo("satietyBeforePct 는 정수여야 합니다.");
        }
        sameRows(v);
    }

    /** items 오류 표 — 첫 오류의 위치 · 메시지가 그대로 나간다 (pydantic {@code loc: msg}). */
    @ParameterizedTest
    @ValueSource(strings = {
        "[]", "\"계란말이\"", "{}", "1", "[null]", "[1]", "[\"x\"]",
        "[{\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":0,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":-1,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":0.001,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":0.005,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":999999.99,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":999999.995,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1000000,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":\"abc\",\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":\"NaN\",\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":null,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":true,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":[1],\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"개\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"G\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\" g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":1}]",
        "[{\"foodRefId\":\"\",\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"   \",\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":1,\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":null,\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\",\"extra\":1}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"food_ref_id\":\"MCT_BANANA\",\"amount\":120,\"unit\":\"g\"}]",
        "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\"},{\"amount\":1}]",
    })
    void items_errors(String items) {
        Vars v = user();
        post(v, foodsBody(items, ""));
        sameRows(v);
    }

    @Test
    void items_count_and_id_length_limits() {
        Vars v = user();
        String one = "{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"}";
        post(v, foodsBody("[" + String.join(",", java.util.Collections.nCopies(51, one)) + "]", ""));
        post(v, foodsBody("[" + String.join(",", java.util.Collections.nCopies(50, one)) + "]", ""));
        post(v, foodsBody("[{\"foodRefId\":\"" + "A".repeat(65) + "\",\"amount\":1,\"unit\":\"g\"}]", ""));
        post(v, foodsBody("[{\"foodRefId\":\"" + "A".repeat(64) + "\",\"amount\":1,\"unit\":\"g\"}]", ""));
        sameRows(v);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<none>", "text/plain", "application/json; charset=utf-8", "application/jsonx",
        "Application/json", "multipart/form-data", "multipart/form-data; boundary=", " application/json"})
    void content_types(String contentType) {
        Vars v = user();
        String body = foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"}]", "");
        Map<String, String> headers = "<none>".equals(contentType) ? as("user")
                : Map.of("Content-Type", contentType, "X-User-Id", "{user}");
        both("POST", MEALS, headers, body, v);
        sameRows(v);
    }

    /** 헤더는 유효한 UUID 인데 사용자가 없다 — 스냅숏 · 끼니 INSERT 가 FK 로 죽는다. */
    @Test
    void unknown_user() {
        Vars v = new Vars().put("user", GHOST, GHOST);
        post(v, "{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + EATEN_AT + "\",\"skipped\":true}");
        post(v, foodsBody("[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":1,\"unit\":\"g\"}]", ""));
        send(v, photo("a.jpg", "image/jpeg", JPEG));
        both("GET", MEALS, as("user"), null, v);
        both("GET", MEALS + "/calendar?month=2026-10", as("user"), null, v);
        assertThat(jdbc.queryForObject("select count(*) from meals where user_id = ?::uuid", Long.class, GHOST)).isZero();
    }

    // ── GET /meals ────────────────────────────────────────

    @Test
    void list_empty_and_header_errors() {
        Vars v = user();
        both("GET", MEALS, as("user"), null, v);
        both("GET", MEALS, Map.of(), null);
        both("GET", MEALS, Map.of("X-User-Id", "x"), null);
        both("GET", MEALS + "?limit=0", Map.of(), null); // 헤더(401)가 쿼리(422)보다 먼저
        both("GET", MEALS + "?cursor=!!", Map.of(), null);
    }

    static String skipped(int i) {
        String at = String.format("2026-10-%02dT%02d:00:00+09:00", 1 + i / 4, 6 + (i % 4) * 4);
        String type = new String[] {"BREAKFAST", "LUNCH", "DINNER", "SNACK"}[i % 4];
        return "{\"mealType\":\"" + type + "\",\"eatenAt\":\"" + at + "\",\"skipped\":true}";
    }

    @Test
    void pages_follow_each_sides_cursor() {
        Vars v = user();
        for (int i = 0; i < 25; i++) {
            post(v, skipped(i));
        }
        Exchange first = get(v, MEALS + "?limit=10", "/data/nextCursor");
        first.capture(v, "c1", "/data/nextCursor");
        assertSameCursor(first);
        Exchange second = get(v, MEALS + "?limit=10&cursor={c1}", "/data/nextCursor");
        second.capture(v, "c2", "/data/nextCursor");
        assertSameCursor(second);
        both("GET", MEALS + "?limit=10&cursor={c2}", as("user"), null, v); // 마지막 — nextCursor null
        both("GET", MEALS + "?limit=25", as("user"), null, v);
        get(v, MEALS + "?limit=24", "/data/nextCursor");

        // 교차: Python 커서를 Java 에, Java 커서를 Python 에 — 형식이 서로 읽히는지만 본다.
        // 커서는 자리표시자로 넘긴다 (Java 커서에는 매번 다른 id 가 들어 있어 녹화 입력에 넣지 않는다)
        v.put("crossed", v.java.get("c1"), v.python.get("c1"));
        assertThat(java("GET", MEALS + "?cursor={crossed}", as("user"), null, v).status()).isEqualTo(200);
        assertThat(python("GET", MEALS + "?cursor={crossed}", as("user"), null, v).status()).isEqualTo(200);
    }

    /** 커서를 풀면 {@code eatenAt.isoformat()|uuid} — uuid 만 다르다. */
    static void assertSameCursor(Exchange e) {
        Exchange.Pair c = e.capture("/data/nextCursor");
        String py = new String(Base64.getUrlDecoder().decode(c.python()), StandardCharsets.UTF_8);
        String jv = new String(Base64.getUrlDecoder().decode(c.java()), StandardCharsets.UTF_8);
        assertThat(JsonShape.withoutUuids(jv)).isEqualTo(JsonShape.withoutUuids(py));
        assertThat(py).contains("|");
    }

    @ParameterizedTest
    @ValueSource(strings = {"!!", "abc", "eA==", "eHx5", "MjAyNi0xMC0yNFQxMjozMDowMCswOTowMHx4",
        "MjAyNi0xMC0yNFQxMjozMDowMHwwMDAwMDAwMC0wMDAwLTQwMDAtODAwMC0wMDAwMDAwMDAwMDA=", "", "%20", "a%3D%3D",
        "_-_-", "////", "MjAyNi0xMC0yNFQxMjozMDowMCswOTowMHwwMDAwMDAwMC0wMDAwLTQwMDAtODAwMC0wMDAwMDAwMDAwMDA"})
    void broken_cursors(String cursor) {
        Vars v = user();
        both("GET", MEALS + "?cursor=" + cursor, as("user"), null, v);
    }

    @Test
    void forged_cursor_with_offset_and_naive_time() {
        Vars v = user();
        post(v, skipped(0));
        for (String raw : new String[] {"2026-12-01T00:00:00+09:00|" + GHOST, "2026-12-01T00:00:00|" + GHOST,
            "2026-12-01|" + GHOST, "2026-12-01T00:00:00Z|" + GHOST.toUpperCase(), "2026-12-01T00:00:00+09:00|{" + GHOST + "}"}) {
            String cursor = Base64.getUrlEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
            both("GET", MEALS + "?cursor=" + cursor, as("user"), null, v);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "%225%22", "5.0", "x", "", "1", "100", "+3", "%205%20", "1_0", "-1", "5.5",
        "99999999999999999999"})
    void limits(String limit) {
        Vars v = user();
        post(v, skipped(0));
        post(v, skipped(1));
        get(v, MEALS + "?limit=" + limit, "/data/nextCursor");
    }

    @Test
    void list_excludes_deleted_and_other_users_meals_and_shows_states() {
        Vars v = medicated();
        Vars other = user();
        post(other, skipped(0));
        // 삭제된 끼니
        meal(v, "gone");
        sql(v, "gone", "update meals set deleted_at = now() where id = ?");
        // 항목 0 개 (사진 분석 실패)
        send(v, form("BREAKFAST", "2026-10-20T08:00:00+09:00").file("image", "a.jpg", "image/jpeg", JPEG).build())
                .capture(v, "failed", "/data/mealId");
        sql(v, "failed", "update meals set status = 'FAILED' where id = ?");
        // 식사 안 함 (scores null)
        post(v, skipped(5));
        // 평가 행이 있는 끼니 — 반올림 (72.50 → 72, 33.51 → 34, 50.49 → 50: Python round 는 은행가)
        meal(v, "scored", "{\"mealType\":\"DINNER\",\"eatenAt\":\"2026-10-21T19:00:00+09:00\",\"items\":["
                + "{\"foodRefId\":\"MCT_SOUP\",\"amount\":300,\"unit\":\"ml\"}]}");
        sql(v, "scored", "update meals set status = 'EVALUATED' where id = ?");
        sql(v, "scored", "insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                + " satiety_score) values (gen_random_uuid(), ?, 'TITRATION', 72.50, 33.51, 50.49)");
        meal(v, "scored2", "{\"mealType\":\"SNACK\",\"eatenAt\":\"2026-10-22T15:00:00+09:00\",\"items\":["
                + "{\"foodRefId\":\"MCT_BANANA\",\"amount\":1,\"unit\":\"g\"}]}");
        sql(v, "scored2", "insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                + " satiety_score) values (gen_random_uuid(), ?, 'TITRATION', 73.50, null, 0.50)");
        both("GET", MEALS, as("user"), null, v);
        get(v, MEALS + "?limit=2", "/data/nextCursor");
        sameRows(v);
    }

    // ── 경로 변형 ─────────────────────────────────────────

    @Test
    void options() {
        both("OPTIONS", MEALS, Map.of(), null);
    }

    /** 끝 슬래시 — Caddy 가 Python 으로 보낸다 (README 「알려진 의도된 차이」 범주): Python 307 · Java 404. */
    @Test
    void trailing_slash_is_a_known_difference() {
        Vars v = user();
        assertThat(python("GET", MEALS + "/", as("user"), null, v).status()).isEqualTo(307);
        assertThat(java("GET", MEALS + "/", as("user"), null, v).status()).isEqualTo(404);
    }

    @Test
    void method_not_allowed() {
        both("PUT", MEALS, Map.of(), null);
        both("DELETE", MEALS, Map.of(), null);
    }
}
