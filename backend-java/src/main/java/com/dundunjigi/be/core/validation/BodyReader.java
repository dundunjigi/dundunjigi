package com.dundunjigi.be.core.validation;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 요청 본문을 pydantic {@code CamelModel} 처럼 읽는다.
 *
 * <p>{@code CamelModel} 이 {@code populate_by_name=True} 라 Python 은 camelCase 별칭과 snake_case 필드 이름을 <b>둘 다</b> 받는다
 * ({@code "doseMg"} · {@code "dose_mg"}). 둘을 함께 보내면 pydantic 은 별칭을 쓰고 다른 하나는 "모르는 키" 가 된다 — 그래서
 * {@code extra="forbid"} 모델({@link #of}, 투약)은 422, 기본 모델({@link #lenient}, 식사 항목)은 별칭 값으로 통과한다
 * (테스트 이미지 pydantic 2.14.4 에서 확인). Jackson {@code @JsonAlias} 로는 이 조합을 낼 수 없어 노드를 직접 읽는다.
 */
public final class BodyReader {

    private final JsonNode body;

    private BodyReader(JsonNode body) {
        this.body = body;
    }

    /**
     * 객체가 아니면(배열 · null · 문자열) 422. 아는 필드(각 {@code camel} 과 그 snake_case)가 아닌 키가 있으면 422.
     */
    public static BodyReader of(JsonNode body, String... camelFields) {
        if (body == null || !body.isObject()) {
            throw new RequestValidationError("body", "model_type");
        }
        Set<String> known = new HashSet<>();
        for (String f : camelFields) {
            known.add(f);
            known.add(snake(f));
            // 한 단어 필드(snake 와 이름이 같다)는 두 이름이 아니다 — 빼지 않으면 그 필드가 늘 422 가 된다
            if (!f.equals(snake(f)) && body.has(f) && body.has(snake(f))) {
                throw new RequestValidationError("body", "alias_and_name");
            }
        }
        for (Iterator<String> it = body.propertyNames().iterator(); it.hasNext(); ) {
            String key = it.next();
            if (!known.contains(key)) {
                throw new RequestValidationError("body", "extra_forbidden"); // 키 이름도 남기지 않는다 — 사용자가 보낸 글자다
            }
        }
        return new BodyReader(body);
    }

    /**
     * {@code extra} 기본값(무시) 모델. 객체가 아니면 422, 모르는 키 · 두 이름 동시 전송은 그대로 둔다 ({@link #get} 이 별칭을
     * 먼저 본다).
     */
    public static BodyReader lenient(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new RequestValidationError("body", "model_attributes_type");
        }
        return new BodyReader(body);
    }

    /** 필드 노드 (camelCase 가 있으면 그것, 없으면 snake_case). 없으면 null, 명시 null 이면 NullNode. */
    public JsonNode get(String camel) {
        JsonNode v = body.get(camel);
        return v != null ? v : body.get(snake(camel));
    }

    /** 없거나 명시 null 이면 null. */
    public JsonNode present(String camel) {
        JsonNode v = get(camel);
        return v == null || v.isNull() ? null : v;
    }

    public static String snake(String camel) {
        return camel.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
    }
}
