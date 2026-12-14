package com.dundunjigi.be.domain.feedback;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 저장된 끼니 제안 한 건. {@code crud/feedback.py::parse_suggestions} 와 같은 규칙 — 컬럼이 JSONB 라 아무 모양이나 올 수 있어,
 * 이름 · 조언이 빈 문자열이거나 문자열이 아닌 원소는 버린다. 문자열이 아닌 food id 는 null 이다.
 */
public record StoredSuggestion(String foodName, String advice, String foodRefId) {

    public static List<StoredSuggestion> parseAll(JsonNode stored) {
        if (stored == null || !stored.isArray()) {
            return List.of();
        }
        List<StoredSuggestion> valid = new ArrayList<>();
        for (JsonNode item : stored) {
            String name = text(item, "foodName");
            String advice = text(item, "advice");
            if (name != null && !name.isEmpty() && advice != null && !advice.isEmpty()) {
                valid.add(new StoredSuggestion(name, advice, text(item, "candidateFoodRefId")));
            }
        }
        return valid;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
