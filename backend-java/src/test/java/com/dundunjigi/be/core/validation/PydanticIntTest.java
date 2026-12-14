package com.dundunjigi.be.core.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.RequestValidationError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** 규칙은 UserStatesContractTest · MedicationsContractTest 로 Python 과 맞춘 것. */
class PydanticIntTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static Integer parse(String json) {
        return PydanticInt.parse(JSON.readTree(json), "f");
    }

    @Test
    void accepted_shapes() {
        assertThat(parse("null")).isNull();
        assertThat(parse("3")).isEqualTo(3);
        assertThat(parse("3.0")).isEqualTo(3);
        assertThat(parse("3e0")).isEqualTo(3);
        assertThat(parse("true")).isEqualTo(1);
        assertThat(parse("false")).isEqualTo(0);
        assertThat(parse("\" 3 \"")).isEqualTo(3);
        assertThat(parse("\"3.0\"")).isEqualTo(3);
        assertThat(parse("\"+3\"")).isEqualTo(3);
        assertThat(parse("\"1_0\"")).isEqualTo(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.5", "\"2.5\"", "\"3.\"", "\"\"", "[3]", "{}", "1e400", "-1e400", "1e20"})
    void rejected_shapes(String json) {
        assertThatThrownBy(() -> parse(json)).isInstanceOf(RequestValidationError.class);
    }
}
