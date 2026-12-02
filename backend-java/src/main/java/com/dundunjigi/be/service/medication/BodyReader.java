package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.domain.medication.DrugName;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 투약 요청 본문을 pydantic {@code CamelModel(extra="forbid")} 처럼 읽는다.
 *
 * <p>{@code CamelModel} 이 {@code populate_by_name=True} 라 Python 은 camelCase 별칭과 snake_case 필드 이름을 <b>둘 다</b> 받는다
 * ({@code "doseMg"} · {@code "dose_mg"}). 한 필드를 두 이름으로 <b>함께</b> 보내면 422 다 (테스트 이미지의 pydantic —
 * 로컬 pydantic 2.13 은 별칭을 고르고 넘어가지만 계약 비교는 이미지 쪽이 정본이다). Jackson {@code @JsonAlias} 로는 이 조합을
 * 낼 수 없어 노드를 직접 읽는다.
 */
final class BodyReader {

    private final JsonNode body;

    private BodyReader(JsonNode body) {
        this.body = body;
    }

    /**
     * 객체가 아니면(배열 · null · 문자열) 422. 아는 필드(각 {@code camel} 과 그 snake_case)가 아닌 키가 있으면 422.
     */
    static BodyReader of(JsonNode body, String... camelFields) {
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

    /** 필드 노드 (camelCase 또는 snake_case). 없으면 null, 명시 null 이면 NullNode. */
    JsonNode get(String camel) {
        JsonNode v = body.get(camel);
        return v != null ? v : body.get(snake(camel));
    }

    /** 없거나 명시 null 이면 null. */
    JsonNode present(String camel) {
        JsonNode v = get(camel);
        return v == null || v.isNull() ? null : v;
    }

    /** {@code DrugName} — 문자열이고 값이 글자 그대로 같아야 한다 (Python str Enum). */
    static DrugName drug(JsonNode node, String field) {
        if (!node.isString()) {
            throw new RequestValidationError(field, "enum");
        }
        return DrugName.fromValue(node.asString()).orElseThrow(() -> new RequestValidationError(field, "enum"));
    }

    static String snake(String camel) {
        return camel.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
    }
}
