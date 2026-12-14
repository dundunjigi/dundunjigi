package com.dundunjigi.be.api.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.domain.meal.MealType;
import jakarta.servlet.http.Part;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockPart;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/** 정본 endpoints/meals.py::parse_meal_input — 분기마다 하나 이상, 메시지는 Python detail 글자 그대로. */
class MealInputParserTest {

    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00};
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
    static final String AT = "2026-09-23T12:30:00+09:00";

    static void rejects(MockHttpServletRequest request, String detail) {
        assertThatThrownBy(() -> MealInputParser.parse(request))
                .isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.getMessage()).isEqualTo(detail);
                    assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(e.httpStatus()).isEqualTo(422);
                });
    }

    static MockHttpServletRequest raw(String contentType, String body) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/v1/meals");
        if (contentType != null) {
            r.addHeader("Content-Type", contentType);
        }
        if (body != null) {
            r.setContent(body.getBytes(StandardCharsets.UTF_8));
        }
        return r;
    }

    static MockHttpServletRequest json(String body) {
        return raw("application/json", body);
    }

    @Nested
    class ContentType {
        @Test
        void missing_header_is_an_empty_string() {
            rejects(raw(null, "{}"), "지원하지 않는 Content-Type 입니다: ''");
        }

        @Test
        void other_types_are_rejected_with_repr() {
            rejects(raw("text/plain", "x"), "지원하지 않는 Content-Type 입니다: 'text/plain'");
            rejects(raw("multipart/mixed; boundary=x", "x"), "지원하지 않는 Content-Type 입니다: 'multipart/mixed; boundary=x'");
        }

        /** Python 은 헤더 원문에 startswith — 대소문자를 가린다. */
        @Test
        void prefix_is_case_sensitive() {
            rejects(raw("Application/JSON", "{}"), "지원하지 않는 Content-Type 입니다: 'Application/JSON'");
        }

        @Test
        void json_prefix_is_enough() {
            ParsedMealInput p = MealInputParser.parse(raw("application/json-patch+json",
                    "{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + AT + "\",\"skipped\":true}"));
            assertThat(p.skipped()).isTrue();
        }
    }

    @Nested
    class Json {
        @ParameterizedTest
        @ValueSource(strings = {"{", "", " ", "{} {}", "[1,]", "{'a':1}", "{\"a\":01}"})
        void syntax_error(String body) {
            rejects(json(body), "잘못된 JSON 입니다.");
        }

        @Test
        void not_an_object() {
            rejects(json("[]"), "JSON 객체여야 합니다.");
            rejects(json("null"), "JSON 객체여야 합니다.");
        }

        @Test
        void raw_text_is_rejected_whatever_its_value() {
            rejects(json("{\"rawText\":null,\"skipped\":\"x\"}"),
                    "rawText 는 더 이상 받지 않습니다. 고른 음식을 items 로 보내 주세요.");
        }

        @Test
        void skipped_must_be_a_bool() {
            rejects(json("{\"skipped\":\"true\"}"), "skipped 는 true/false 여야 합니다.");
            rejects(json("{\"skipped\":null}"), "skipped 는 true/false 여야 합니다.");
            rejects(json("{\"skipped\":1}"), "skipped 는 true/false 여야 합니다.");
        }

        @Test
        void skipped_rejects_items_then_satiety() {
            rejects(json("{\"skipped\":true,\"satietyBeforePct\":1,\"items\":[]}"),
                    "skipped 가 true 이면 items 를 보낼 수 없습니다.");
            rejects(json("{\"skipped\":true,\"satietyBeforePct\":0}"),
                    "skipped 가 true 이면 satietyBeforePct 를 보낼 수 없습니다.");
        }

        @Test
        void skipped_checks_meal_type_then_eaten_at() {
            rejects(json("{\"skipped\":true,\"items\":null}"), "mealType 은 필수입니다.");
            rejects(json("{\"skipped\":true,\"mealType\":\"LUNCH\"}"), "eatenAt 은 필수입니다.");
        }

        @Test
        void skipped_meal() {
            ParsedMealInput p = MealInputParser.parse(json(
                    "{\"skipped\":true,\"mealType\":\"DINNER\",\"eatenAt\":\"" + AT + "\",\"satietyBeforePct\":null}"));
            assertThat(p.skipped()).isTrue();
            assertThat(p.mealType()).isEqualTo(MealType.DINNER);
            assertThat(p.eatenAt().isoformat()).isEqualTo(AT);
            assertThat(p.items()).isNull();
            assertThat(p.imageBytes()).isNull();
            assertThat(p.satietyBeforePct()).isNull();
        }

        @Test
        void items_are_required_before_anything_else() {
            rejects(json("{\"items\":null}"), "items 는 필수입니다.");
            rejects(json("{\"skipped\":false}"), "items 는 필수입니다.");
        }

        @Test
        void order_is_meal_type_eaten_at_satiety_items() {
            rejects(json("{\"items\":1,\"satietyBeforePct\":\"x\",\"eatenAt\":\"x\",\"mealType\":\"x\"}"),
                    "알 수 없는 mealType 입니다: 'x'");
            rejects(json("{\"items\":1,\"satietyBeforePct\":\"x\",\"eatenAt\":\"x\",\"mealType\":\"LUNCH\"}"),
                    "eatenAt 형식이 올바르지 않습니다: 'x'");
            rejects(json("{\"items\":1,\"satietyBeforePct\":\"x\",\"eatenAt\":\"" + AT + "\",\"mealType\":\"LUNCH\"}"),
                    "satietyBeforePct 는 정수여야 합니다.");
            rejects(json("{\"items\":1,\"eatenAt\":\"" + AT + "\",\"mealType\":\"LUNCH\"}"),
                    "items: Input should be a valid list");
        }

        @Test
        void foods() {
            ParsedMealInput p = MealInputParser.parse(json("{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + AT
                    + "\",\"satietyBeforePct\":\" 40 \",\"items\":[{\"foodRefId\":\"F1\",\"amount\":120,\"unit\":\"g\"}]}"));
            assertThat(p.skipped()).isFalse();
            assertThat(p.satietyBeforePct()).isEqualTo(40);
            assertThat(p.items()).containsExactly(new SelectedFoodRequest("F1", new BigDecimal("120.00"), "g"));
        }
    }

    @Nested
    class CommonFields {
        static String body(String mealType, String eatenAt, String pct) {
            return "{\"items\":[{\"foodRefId\":\"F\",\"amount\":1,\"unit\":\"g\"}],\"mealType\":" + mealType
                    + ",\"eatenAt\":" + eatenAt + (pct == null ? "" : ",\"satietyBeforePct\":" + pct) + "}";
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "\"lunch\"    | 알 수 없는 mealType 입니다: 'lunch'",
            "\" LUNCH\"   | 알 수 없는 mealType 입니다: ' LUNCH'",
            "1            | 알 수 없는 mealType 입니다: 1",
            "true         | 알 수 없는 mealType 입니다: True",
            "[\"LUNCH\"]  | 알 수 없는 mealType 입니다: ['LUNCH']",
            "\"it's\"     | 알 수 없는 mealType 입니다: \"it's\"",
            "null         | mealType 은 필수입니다.",
        })
        void meal_type(String value, String detail) {
            rejects(json(body(value, "\"" + AT + "\"", null)), detail);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "\"x\"                  | eatenAt 형식이 올바르지 않습니다: 'x'",
            "5                      | eatenAt 형식이 올바르지 않습니다: 5",
            "1.5                    | eatenAt 형식이 올바르지 않습니다: 1.5",
            "{}                     | eatenAt 형식이 올바르지 않습니다: {}",
            "null                   | eatenAt 은 필수입니다.",
            "\"2026-09-23T12:30:00\" | eatenAt 에 시간대가 필요합니다. 예: 2026-09-23T12:30:00+09:00",
        })
        void eaten_at(String value, String detail) {
            rejects(json(body("\"BREAKFAST\"", value, null)), detail);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "\"abc\"   | satietyBeforePct 는 정수여야 합니다.",
            "\"5.0\"   | satietyBeforePct 는 정수여야 합니다.",
            "\"1__0\"  | satietyBeforePct 는 정수여야 합니다.",
            "NaN       | satietyBeforePct 는 정수여야 합니다.",
            "Infinity  | satietyBeforePct 는 정수여야 합니다.",
            "[1]       | satietyBeforePct 는 정수여야 합니다.",
            "{}        | satietyBeforePct 는 정수여야 합니다.",
            "101       | satietyBeforePct 는 0~100 사이여야 합니다.",
            "-1        | satietyBeforePct 는 0~100 사이여야 합니다.",
            "\"-1\"    | satietyBeforePct 는 0~100 사이여야 합니다.",
            "100.5e300 | satietyBeforePct 는 0~100 사이여야 합니다.",
            "123456789012345678901234567890 | satietyBeforePct 는 0~100 사이여야 합니다.",
        })
        void satiety_rejected(String value, String detail) {
            rejects(json(body("\"SNACK\"", "\"" + AT + "\"", value)), detail);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "null        | ",
            "\"\"        | ",
            "\" 50 \"    | 50",
            "\"+1_0\"    | 10",
            "\"٥٠\" | 50",
            "\"　 7\" | 7",
            "50.9        | 50",
            "-0.5        | 0",
            "true        | 1",
            "false       | 0",
            "100         | 100",
        })
        void satiety_accepted(String value, Integer expected) {
            assertThat(MealInputParser.parse(json(body("\"SNACK\"", "\"" + AT + "\"", value))).satietyBeforePct())
                    .isEqualTo(expected);
        }
    }

    @Nested
    class Multipart {
        static MockHttpServletRequest form(Part... parts) {
            MockHttpServletRequest r = raw("multipart/form-data; boundary=b", null);
            for (Part p : parts) {
                r.addPart(p);
            }
            return r;
        }

        static MockPart text(String name, String value) {
            return new MockPart(name, value.getBytes(StandardCharsets.UTF_8));
        }

        static MockPart file(String name, String filename, String contentType, byte[] data) {
            MockPart p = new MockPart(name, filename, data);
            if (contentType != null) {
                p.getHeaders().set("Content-Type", contentType);
            }
            return p;
        }

        static MockPart image(byte[] data) {
            return file("image", "a.png", "image/png", data);
        }

        @Test
        void image_is_required_as_a_file() {
            rejects(form(text("mealType", "LUNCH")), "image 파일이 필요합니다.");
            rejects(form(text("image", "not a file")), "image 파일이 필요합니다.");
        }

        @Test
        void content_type_is_compared_verbatim() {
            rejects(form(file("image", "a.gif", "image/gif", JPEG)), "지원하지 않는 이미지 형식입니다: 'image/gif'");
            rejects(form(file("image", "a.jpg", "image/JPEG", JPEG)), "지원하지 않는 이미지 형식입니다: 'image/JPEG'");
            rejects(form(file("image", "a.jpg", null, JPEG)), "지원하지 않는 이미지 형식입니다: None");
        }

        @Test
        void bytes_are_checked_empty_size_signature() {
            rejects(form(image(new byte[0])), "빈 이미지 파일입니다.");
            byte[] big = Arrays.copyOf(PNG, MealInputParser.MAX_IMAGE_BYTES + 1);
            rejects(form(image(big)), "이미지 파일은 10MB 를 넘을 수 없습니다.");
            rejects(form(image("GIF89a".getBytes(StandardCharsets.US_ASCII))), "이미지 파일 형식이 올바르지 않습니다.");
            rejects(form(image(new byte[] {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'})),
                    "이미지 파일 형식이 올바르지 않습니다.");
        }

        @Test
        void exactly_ten_megabytes_is_fine() {
            byte[] limit = Arrays.copyOf(JPEG, MealInputParser.MAX_IMAGE_BYTES);
            ParsedMealInput p = MealInputParser.parse(form(file("image", "x.jpg", "image/jpeg", limit),
                    text("mealType", "LUNCH"), text("eatenAt", AT)));
            assertThat(p.imageBytes()).hasSize(MealInputParser.MAX_IMAGE_BYTES);
        }

        @Test
        void fields_are_checked_after_the_image() {
            rejects(form(image(PNG)), "mealType 은 필수입니다.");
            rejects(form(image(PNG), text("mealType", "lunch")), "알 수 없는 mealType 입니다: 'lunch'");
            rejects(form(image(PNG), text("mealType", "LUNCH")), "eatenAt 은 필수입니다.");
            rejects(form(image(PNG), text("mealType", "LUNCH"), text("eatenAt", "어제")),
                    "eatenAt 형식이 올바르지 않습니다: '어제'");
            rejects(form(image(PNG), text("mealType", "LUNCH"), text("eatenAt", AT), text("satietyBeforePct", "1.0")),
                    "satietyBeforePct 는 정수여야 합니다.");
            rejects(form(image(PNG), text("mealType", "LUNCH"), text("eatenAt", AT), text("satietyBeforePct", "101")),
                    "satietyBeforePct 는 0~100 사이여야 합니다.");
        }

        @Test
        void a_file_in_a_text_field_is_not_an_int() {
            rejects(form(image(PNG), text("mealType", "LUNCH"), text("eatenAt", AT),
                    file("satietyBeforePct", "s.txt", "text/plain", "50".getBytes(StandardCharsets.US_ASCII))),
                    "satietyBeforePct 는 정수여야 합니다.");
        }

        @Test
        void photo_meal() {
            ParsedMealInput p = MealInputParser.parse(form(file("image", "dir/x.webp", "image/webp", WEBP),
                    text("mealType", "BREAKFAST"), text("eatenAt", AT), text("satietyBeforePct", "")));
            assertThat(p.mealType()).isEqualTo(MealType.BREAKFAST);
            assertThat(p.imageBytes()).isEqualTo(WEBP);
            assertThat(p.imageFilename()).isEqualTo("dir/x.webp");
            assertThat(p.satietyBeforePct()).isNull();
            assertThat(p.items()).isNull();
            assertThat(p.skipped()).isFalse();
        }

        /** Starlette FormData.get 은 같은 이름의 마지막 값을 준다. */
        @Test
        void last_value_wins() {
            ParsedMealInput p = MealInputParser.parse(form(text("image", "x"), image(PNG),
                    text("mealType", "x"), text("mealType", "DINNER"), text("eatenAt", AT),
                    text("satietyBeforePct", "x"), text("satietyBeforePct", "30")));
            assertThat(p.mealType()).isEqualTo(MealType.DINNER);
            assertThat(p.satietyBeforePct()).isEqualTo(30);
            rejects(form(image(PNG), text("image", "x")), "image 파일이 필요합니다.");
        }

        /** Starlette MultiPartParser(max_part_size=1MB) → HTTPException(400). 파일 파트는 한도가 없다. */
        @Test
        void a_text_field_over_one_megabyte_is_a_bad_request() {
            MockHttpServletRequest r = form(image(PNG), text("mealType", "x".repeat(1024 * 1024 + 1)));
            assertThatThrownBy(() -> MealInputParser.parse(r))
                    .isInstanceOfSatisfying(ApiError.class, e -> {
                        assertThat(e.getMessage()).isEqualTo("Part exceeded maximum size of 1024KB.");
                        assertThat(e.code()).isEqualTo(ErrorCode.BAD_REQUEST);
                        assertThat(e.httpStatus()).isEqualTo(400);
                    });
            rejects(form(image(PNG), text("mealType", "x".repeat(1024 * 1024))),
                    "알 수 없는 mealType 입니다: '" + "x".repeat(1024 * 1024) + "'");
        }

        @Test
        void parse_failures_become_spring_multipart_exceptions() {
            assertThatThrownBy(() -> MealInputParser.parse(failing(new IllegalStateException(new RuntimeException(
                    "the request was rejected because its size (20000000) exceeds the configured maximum (12582912)")))))
                    .isInstanceOf(MaxUploadSizeExceededException.class);
            assertThatThrownBy(() -> MealInputParser.parse(failing(new java.io.IOException("Stream ended unexpectedly"))))
                    .isInstanceOf(MultipartException.class)
                    .isNotInstanceOf(MaxUploadSizeExceededException.class);
        }

        static MockHttpServletRequest failing(Exception e) {
            MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/v1/meals") {
                @Override
                public Collection<Part> getParts() throws java.io.IOException {
                    if (e instanceof java.io.IOException io) {
                        throw io;
                    }
                    throw (RuntimeException) e;
                }
            };
            r.addHeader("Content-Type", "multipart/form-data; boundary=b");
            return r;
        }
    }

    /** Python 3.12 {@code PurePosixPath(name).suffix} (테스트 이미지에서 뽑은 값). */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "NULL", value = {
        "a.jpg       | .jpg",
        "a.JPG       | .JPG",
        ".jpg        | ``",
        "a.          | ``",
        "a.tar.gz    | .gz",
        "dir/x.png   | .png",
        "a\\b.png    | .png",
        "``          | ``",
        "NULL        | ``",
        "dir/x.png/  | .png",
        "a/.         | ``",
        "..          | ``",
        "a..         | ``",
        "x/..        | ``",
        "/           | ``",
        "a.b/c       | ``",
        "`. .png`    | .png",
        "` .png`     | .png",
        "a.png.      | ``",
        "`a. `       | `. `",
        "한글.웹p    | .웹p",
    })
    void python_suffix(String filename, String suffix) {
        assertThat(MealInputParser.pythonSuffix(filename)).isEqualTo(suffix);
    }

    @Test
    void every_allowed_signature_parses() {
        for (byte[] bytes : List.of(JPEG, PNG, WEBP)) {
            assertThat(MealInputParser.hasKnownImageSignature(bytes)).isTrue();
        }
        assertThat(MealInputParser.hasKnownImageSignature(new byte[] {(byte) 0xFF, (byte) 0xD8})).isFalse();
    }
}
