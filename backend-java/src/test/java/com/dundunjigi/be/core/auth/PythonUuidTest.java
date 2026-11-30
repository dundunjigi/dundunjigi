package com.dundunjigi.be.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PythonUuidTest {

    private static final UUID EXPECTED = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @ParameterizedTest
    @ValueSource(strings = {
        "11111111-2222-3333-4444-555555555555",
        "11111111222233334444555555555555",
        "{11111111-2222-3333-4444-555555555555}",
        "urn:uuid:11111111-2222-3333-4444-555555555555",
    })
    void accepts_what_python_accepts(String raw) {
        assertThat(PythonUuid.parse(raw)).isEqualTo(EXPECTED);
    }

    @Test
    void accepts_uppercase_hex() {
        assertThat(PythonUuid.parse("AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"))
                .isEqualTo(UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "garbage", "1-1-1-1-1", "11111111-2222-3333-4444-55555555555", "zzzzzzzz-2222-3333-4444-555555555555"})
    void rejects_what_python_rejects(String raw) {
        assertThatThrownBy(() -> PythonUuid.parse(raw)).isInstanceOf(IllegalArgumentException.class);
    }
}
