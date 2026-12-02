package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/** application.yml 의 Jackson 설정과 JsonConfig 가 실제 앱의 JsonMapper 에 적용됐는지 본다. */
class JsonSettingsIntegrationTest extends IntegrationTest {

    record Req(String name, int count) {}

    @Autowired
    JsonMapper mapper;

    @Test
    void ok_body_still_parses() {
        assertThat(mapper.readValue("{\"name\":\"a\",\"count\":2}", Req.class)).isEqualTo(new Req("a", 2));
    }

    @Test
    void unknown_property_is_rejected() {
        assertThatThrownBy(() -> mapper.readValue("{\"name\":\"a\",\"count\":2,\"extra\":1}", Req.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    void float_into_int_is_rejected() {
        assertThatThrownBy(() -> mapper.readValue("{\"name\":\"a\",\"count\":2.5}", Req.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    void number_and_boolean_into_string_are_rejected() {
        assertThatThrownBy(() -> mapper.readValue("{\"name\":7,\"count\":2}", Req.class)).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> mapper.readValue("{\"name\":1.5,\"count\":2}", Req.class)).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> mapper.readValue("{\"name\":true,\"count\":2}", Req.class)).isInstanceOf(Exception.class);
    }

    enum Color { RED, GREEN }

    record Paint(Color color) {}

    @Test
    void number_into_enum_is_rejected() {
        assertThat(mapper.readValue("{\"color\":\"GREEN\"}", Paint.class)).isEqualTo(new Paint(Color.GREEN));
        assertThatThrownBy(() -> mapper.readValue("{\"color\":1}", Paint.class)).isInstanceOf(Exception.class);
    }

    @Test
    void enum_names_must_match_exactly() {
        assertThat(mapper.readValue("{\"color\":null}", Paint.class)).isEqualTo(new Paint(null));
        for (String bad : new String[] {"\"1\"", "\" GREEN\"", "\"GREEN \"", "\"green\"", "\"\"", "true", "1.0", "[\"GREEN\"]"}) {
            assertThatThrownBy(() -> mapper.readValue("{\"color\":" + bad + "}", Paint.class))
                    .as(bad).isInstanceOf(Exception.class);
        }
    }

    record Prescription(DrugName drug) {}

    /** 값이 한글인 열거형은 @JsonValue 값으로 읽고 쓴다 — 상수 이름은 받지 않는다. */
    @Test
    void json_value_enum_uses_its_value_strictly() {
        assertThat(mapper.readValue("{\"drug\":\"위고비\"}", Prescription.class)).isEqualTo(new Prescription(DrugName.WEGOVY));
        assertThat(mapper.writeValueAsString(new Prescription(DrugName.MOUNJARO))).isEqualTo("{\"drug\":\"마운자로\"}");
        for (String bad : new String[] {"\"WEGOVY\"", "\" 위고비\"", "\"위고비 \"", "\"0\"", "0"}) {
            assertThatThrownBy(() -> mapper.readValue("{\"drug\":" + bad + "}", Prescription.class))
                    .as(bad).isInstanceOf(Exception.class);
        }
    }
}
