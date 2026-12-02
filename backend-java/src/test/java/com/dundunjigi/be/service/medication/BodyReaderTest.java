package com.dundunjigi.be.service.medication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.RequestValidationError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** 규칙은 MedicationsContractTest 로 Python 과 맞춘 것. 여기서는 계약 비교가 닿지 않는 한 단어 필드를 본다. */
class BodyReaderTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static BodyReader read(String json, String... fields) {
        return BodyReader.of(JSON.readTree(json), fields);
    }

    @Test
    void camel_and_snake_names_are_both_accepted() {
        assertThat(read("{\"doseMg\":1}", "doseMg").get("doseMg").intValue()).isEqualTo(1);
        assertThat(read("{\"dose_mg\":2}", "doseMg").get("doseMg").intValue()).isEqualTo(2);
        assertThat(read("{\"doseMg\":null}", "doseMg").present("doseMg")).isNull();
        assertThat(read("{}", "doseMg").get("doseMg")).isNull();
    }

    /** 한 단어 필드는 snake_case 이름이 같아 "두 이름" 이 아니다 — 이 검사에 걸리면 그 필드는 늘 422 였다. */
    @Test
    void single_word_field_is_not_two_names() {
        assertThat(read("{\"note\":\"x\"}", "note", "doseMg").get("note").asString()).isEqualTo("x");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"doseMg\":1,\"dose_mg\":1}", "{\"dose_mg\":1,\"doseMg\":null}", "{\"x\":1}", "{\"DoseMg\":1}", "[]", "null", "1",
    })
    void rejected(String json) {
        assertThatThrownBy(() -> read(json, "doseMg", "note")).isInstanceOf(RequestValidationError.class);
    }
}
