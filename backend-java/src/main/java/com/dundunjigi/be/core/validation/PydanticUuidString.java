package com.dundunjigi.be.core.validation;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 경로 파라미터 같은 문자열을 pydantic v2 {@code uuid.UUID} 처럼 읽는다 (Rust {@code uuid::Uuid::parse_str} 규칙).
 *
 * <p>X-User-Id 의 {@code core.auth.PythonUuid}(Python {@code uuid.UUID(str)})와 규칙이 다르다 — 그쪽은 중괄호를 몇 개든
 * 떼고 하이픈을 아무 데나 허용한다. 여기는 네 모양만 받는다:
 * <ul>
 *   <li>32자리 16진수 ({@code 1234…abc})
 *   <li>8-4-4-4-12 하이픈 ({@code 12345678-1234-…})
 *   <li>중괄호로 감싼 하이픈 모양 ({@code {12345678-…}})
 *   <li>{@code urn:uuid:} + 하이픈 모양 (접두어는 소문자만)
 * </ul>
 * 대소문자는 섞여도 되고, 앞뒤 공백은 받지 않는다 (MedicationsContractTest).
 */
public final class PydanticUuidString {

    private static final String HYPHENATED = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final Pattern FORMS = Pattern.compile(
            "[0-9a-fA-F]{32}|" + HYPHENATED + "|\\{" + HYPHENATED + "\\}|urn:uuid:" + HYPHENATED);

    private PydanticUuidString() {}

    public static Optional<UUID> parse(String raw) {
        if (raw == null || !FORMS.matcher(raw).matches()) {
            return Optional.empty();
        }
        String hex = raw.replace("urn:uuid:", "").replace("{", "").replace("}", "").replace("-", "");
        return Optional.of(new UUID(Long.parseUnsignedLong(hex.substring(0, 16), 16),
                Long.parseUnsignedLong(hex.substring(16), 16)));
    }
}
