package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.text.PythonInt;
import com.dundunjigi.be.core.text.PythonRepr;
import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonIsoFormat;
import com.dundunjigi.be.domain.meal.MealType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * POST /meals 본문 → {@link ParsedMealInput}. 정본 endpoints/meals.py::parse_meal_input · _parse_multipart_input ·
 * _parse_json_input. 오류는 Python {@code HTTPException(422, detail)} 과 같은 {@code ApiError(VALIDATION_ERROR, detail, 422)} —
 * 메시지는 글자까지 같다 ({@code repr} 은 {@link PythonRepr}, 시각은 {@link PythonIsoFormat}, 정수는 {@link PythonInt}).
 *
 * <p>Content-Type 은 헤더 원문에 {@code startswith} 로 가른다 (대소문자를 가린다). DB · 디스크는 건드리지 않는다.
 *
 * <p><b>알려진 차이</b>: {@code satietyBeforePct} 가 JSON ±Infinity({@code 1e400}) 면 Python 은 {@code int(inf)} 의
 * OverflowError 로 500 이다 — Java 는 "정수여야" 422 로 둔다. 텍스트 필드 자리에 파일이 오면 Python 은
 * {@code repr(UploadFile)} 을 메시지에 싣는데, 여기서는 Starlette 의 모양을 흉내 낼 뿐 헤더 표기까지 같다고 보장하지 않는다.
 */
public final class MealInputParser {

    static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    /** Starlette MultiPartParser 의 {@code max_part_size} — 파일이 아닌 파트 하나의 상한. */
    static final int MAX_FIELD_BYTES = 1024 * 1024;
    static final Set<String> ALLOWED_IMAGE_CONTENT_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    /** {@code json.loads} 처럼 NaN · Infinity 를 받고, 값 뒤에 남은 글자("Extra data")는 거부한다. */
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
                    .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private MealInputParser() {}

    public static ParsedMealInput parse(HttpServletRequest request) {
        String contentType = Optional.ofNullable(request.getHeader("Content-Type")).orElse("");
        if (contentType.startsWith("multipart/form-data")) {
            return multipart(request);
        }
        if (contentType.startsWith("application/json")) {
            return json(request);
        }
        throw invalid("지원하지 않는 Content-Type 입니다: " + PythonRepr.reprString(contentType));
    }

    // ---------- multipart — 사진 ----------

    private static ParsedMealInput multipart(HttpServletRequest request) {
        // Starlette FormData.get 은 같은 이름의 마지막 값을 준다
        Map<String, Part> last = new HashMap<>();
        for (Part part : parts(request)) {
            if (part.getSubmittedFileName() == null && part.getSize() > MAX_FIELD_BYTES) {
                throw new ApiError(ErrorCode.BAD_REQUEST,
                        "Part exceeded maximum size of " + MAX_FIELD_BYTES / 1024 + "KB.", 400);
            }
            last.put(part.getName(), part);
        }

        Part image = last.get("image");
        if (image == null || image.getSubmittedFileName() == null) {
            throw invalid("image 파일이 필요합니다.");
        }
        String imageType = image.getHeader("Content-Type");
        if (imageType == null || !ALLOWED_IMAGE_CONTENT_TYPES.contains(imageType)) {
            throw invalid("지원하지 않는 이미지 형식입니다: "
                    + (imageType == null ? "None" : PythonRepr.reprString(imageType)));
        }
        byte[] bytes = read(image, MAX_IMAGE_BYTES + 1);
        if (bytes.length == 0) {
            throw invalid("빈 이미지 파일입니다.");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw invalid("이미지 파일은 " + MAX_IMAGE_BYTES / (1024 * 1024) + "MB 를 넘을 수 없습니다.");
        }
        if (!hasKnownImageSignature(bytes)) {
            throw invalid("이미지 파일 형식이 올바르지 않습니다.");
        }

        return new ParsedMealInput(
                mealType(formValue(last.get("mealType"))),
                eatenAt(formValue(last.get("eatenAt"))),
                bytes,
                image.getSubmittedFileName(),
                satietyBeforePct(formValue(last.get("satietyBeforePct"))),
                null,
                false);
    }

    /**
     * 파트를 읽는다 ({@code spring.servlet.multipart.resolve-lazily} 라 여기서 처음 파싱된다). 실패는 Spring 이 즉시 파싱할 때와
     * 같은 예외로 바꾼다 — 크기 초과면 {@link MaxUploadSizeExceededException}, 그 밖은 {@link MultipartException}
     * ({@code GlobalExceptionHandler} 가 Starlette 처럼 응답한다).
     */
    private static Collection<Part> parts(HttpServletRequest request) {
        try {
            return request.getParts();
        } catch (IOException | ServletException | IllegalStateException e) {
            if (sizeExceeded(e)) {
                throw new MaxUploadSizeExceededException(-1, e);
            }
            throw new MultipartException("multipart 본문을 읽지 못했습니다.", e);
        }
    }

    /** {@code StandardMultipartHttpServletRequest#handleParseFailure} 와 같은 판정 — Tomcat 의 크기 초과 메시지. */
    private static boolean sizeExceeded(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String msg = t.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("exceed") && (lower.contains("size") || lower.contains("length"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 텍스트 파트는 문자열(UTF-8, 깨졌으면 latin-1 — Starlette {@code _user_safe_decode}), 파일 파트는 {@link UploadFile}. */
    private static Object formValue(Part part) {
        if (part == null) {
            return null;
        }
        byte[] data = read(part, Integer.MAX_VALUE);
        if (part.getSubmittedFileName() != null) {
            return new UploadFile(part, data.length);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(data, StandardCharsets.ISO_8859_1);
        }
    }

    private static byte[] read(Part part, int max) {
        try (InputStream in = part.getInputStream()) {
            return in.readNBytes(max);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 텍스트 필드 자리에 온 파일. Python 은 {@code UploadFile} 객체 그대로 다음 검증에 넘긴다. */
    private record UploadFile(Part part, int size) {
        /** Starlette {@code UploadFile.__repr__} — {@code UploadFile(filename=…, size=…, headers=Headers({…}))}. */
        String repr() {
            StringBuilder headers = new StringBuilder("{");
            for (String name : part.getHeaderNames()) {
                if (headers.length() > 1) {
                    headers.append(", ");
                }
                headers.append(PythonRepr.reprString(name.toLowerCase(Locale.ROOT))).append(": ")
                        .append(PythonRepr.reprString(part.getHeader(name)));
            }
            return "UploadFile(filename=" + PythonRepr.reprString(part.getSubmittedFileName()) + ", size=" + size
                    + ", headers=Headers(" + headers.append('}') + "))";
        }
    }

    /** 매직 바이트 — Content-Type 헤더는 클라이언트가 마음대로 적는다. */
    static boolean hasKnownImageSignature(byte[] data) {
        if (startsWith(data, 0, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return true; // JPEG
        }
        if (startsWith(data, 0, new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) {
            return true; // PNG
        }
        return startsWith(data, 0, new byte[] {'R', 'I', 'F', 'F'}) && startsWith(data, 8, new byte[] {'W', 'E', 'B', 'P'});
    }

    private static boolean startsWith(byte[] data, int offset, byte[] prefix) {
        return data.length >= offset + prefix.length
                && Arrays.equals(data, offset, offset + prefix.length, prefix, 0, prefix.length);
    }

    // ---------- JSON — 고른 음식 · 식사 안 함 ----------

    private static ParsedMealInput json(HttpServletRequest request) {
        JsonNode body;
        try (InputStream in = request.getInputStream()) {
            body = JSON.readTree(in.readAllBytes());
        } catch (JacksonException e) {
            throw invalid("잘못된 JSON 입니다.");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (body == null || body.isMissingNode()) {
            throw invalid("잘못된 JSON 입니다."); // 빈 본문 · 공백뿐
        }
        if (!body.isObject()) {
            throw invalid("JSON 객체여야 합니다.");
        }
        if (body.has("rawText")) {
            throw invalid("rawText 는 더 이상 받지 않습니다. 고른 음식을 items 로 보내 주세요.");
        }

        JsonNode skippedNode = body.get("skipped");
        if (skippedNode != null && !skippedNode.isBoolean()) {
            throw invalid("skipped 는 true/false 여야 합니다.");
        }
        if (skippedNode != null && skippedNode.booleanValue()) {
            // 안 먹은 끼니에 음식 · 식전 포만감이 함께 오면 어느 쪽이 맞는지 정할 근거가 없다
            for (String field : List.of("items", "satietyBeforePct")) {
                if (!isNone(body.get(field))) {
                    throw invalid("skipped 가 true 이면 " + field + " 를 보낼 수 없습니다.");
                }
            }
            return new ParsedMealInput(mealType(body.get("mealType")), eatenAt(body.get("eatenAt")), null, null, null,
                    null, true);
        }

        if (isNone(body.get("items"))) {
            throw invalid("items 는 필수입니다.");
        }
        MealType mealType = mealType(body.get("mealType"));
        PyDateTime eatenAt = eatenAt(body.get("eatenAt"));
        Integer satiety = satietyBeforePct(body.get("satietyBeforePct"));
        List<SelectedFoodRequest> items = PydanticItemsError.validate(body.get("items"));
        return new ParsedMealInput(mealType, eatenAt, null, null, satiety, items, false);
    }

    // ---------- 공통 필드 — 값은 null · JSON 노드 · 폼 문자열 · UploadFile ----------

    private static boolean isNone(Object value) {
        return value == null || (value instanceof JsonNode n && n.isNull());
    }

    private static String repr(Object value) {
        return switch (value) {
            case String s -> PythonRepr.reprString(s);
            case JsonNode n -> PythonRepr.repr(n);
            case UploadFile f -> f.repr();
            default -> throw new IllegalArgumentException(value.getClass().getName());
        };
    }

    /** Python {@code str(value)}. */
    private static String str(Object value) {
        return switch (value) {
            case String s -> s;
            case JsonNode n -> PythonRepr.str(n);
            case UploadFile f -> f.repr();
            default -> throw new IllegalArgumentException(value.getClass().getName());
        };
    }

    /** {@code MealType(value)} — 값이 열거값 문자열과 정확히 같아야 한다. */
    private static MealType mealType(Object value) {
        if (isNone(value)) {
            throw invalid("mealType 은 필수입니다.");
        }
        String s = value instanceof String text ? text
                : value instanceof JsonNode n && n.isString() ? n.asString() : null;
        for (MealType t : MealType.values()) {
            if (t.name().equals(s)) {
                return t;
            }
        }
        throw invalid("알 수 없는 mealType 입니다: " + repr(value));
    }

    /** {@code datetime.fromisoformat(str(value))} — 시간대가 없으면 거부한다 (KST 인지 UTC 인지 추측하지 않는다). */
    private static PyDateTime eatenAt(Object value) {
        if (isNone(value)) {
            throw invalid("eatenAt 은 필수입니다.");
        }
        PyDateTime at = PythonIsoFormat.parse(str(value))
                .orElseThrow(() -> invalid("eatenAt 형식이 올바르지 않습니다: " + repr(value)));
        if (at.offset() == null) {
            throw invalid("eatenAt 에 시간대가 필요합니다. 예: 2026-09-23T12:30:00+09:00");
        }
        return at;
    }

    /** {@code int(value)} 후 0~100. None · 빈 문자열은 없음. */
    private static Integer satietyBeforePct(Object value) {
        if (isNone(value) || "".equals(value) || (value instanceof JsonNode n && n.isString() && n.asString().isEmpty())) {
            return null;
        }
        BigInteger pct = pythonInt(value).orElseThrow(() -> invalid("satietyBeforePct 는 정수여야 합니다."));
        if (pct.signum() < 0 || pct.compareTo(BigInteger.valueOf(100)) > 0) {
            throw invalid("satietyBeforePct 는 0~100 사이여야 합니다.");
        }
        return pct.intValue();
    }

    /**
     * {@code int(value)}: 문자열은 {@link PythonInt}, bool 은 1/0, 정수는 그대로, 실수는 0 쪽으로 버린다 (NaN 은 ValueError,
     * ±inf 는 Python 에서 OverflowError → 500 이지만 여기서는 422). list · dict · 파일은 TypeError.
     */
    private static Optional<BigInteger> pythonInt(Object value) {
        if (value instanceof String s) {
            return PythonInt.parse(s);
        }
        if (value instanceof JsonNode n) {
            if (n.isString()) {
                return PythonInt.parse(n.asString());
            }
            if (n.isBoolean()) {
                return Optional.of(n.booleanValue() ? BigInteger.ONE : BigInteger.ZERO);
            }
            if (n.isIntegralNumber()) {
                return Optional.of(n.bigIntegerValue());
            }
            if (n.isNumber()) {
                double d = n.doubleValue();
                return Double.isFinite(d) ? Optional.of(new BigDecimal(d).toBigInteger()) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * Python 3.12 {@code PurePosixPath(name).suffix}. 이름은 마지막 경로 조각 ({@code /} 로 나누고 빈 조각 · {@code .} 은
     * 버린다). 마지막 {@code .} 이 맨 앞도 맨 끝도 아니면 거기서부터, 아니면 빈 문자열. null 은 빈 문자열이다.
     */
    static String pythonSuffix(String filename) {
        if (filename == null) {
            return "";
        }
        String name = "";
        for (String piece : filename.split("/")) {
            if (!piece.isEmpty() && !piece.equals(".")) {
                name = piece;
            }
        }
        int i = name.lastIndexOf('.');
        return 0 < i && i < name.length() - 1 ? name.substring(i) : "";
    }

    private static ApiError invalid(String detail) {
        return new ApiError(ErrorCode.VALIDATION_ERROR, detail, 422);
    }
}
