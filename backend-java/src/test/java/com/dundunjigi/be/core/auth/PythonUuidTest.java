package com.dundunjigi.be.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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

    private static final String H = "11111111222233334444555555555555";

    static List<String> intAccepts() {
        return List.of("+" + H.substring(1), " " + H.substring(1), H.substring(1) + "\t", "\u00a0" + H.substring(1),
                H.substring(0, 4) + "_" + H.substring(5), "0x" + H.substring(2), "0X_" + H.substring(3),
                "\uff10x" + H.substring(2));
    }

    static List<String> intRejects() {
        return List.of(H.substring(0, 2) + "__" + H.substring(4), "_" + H.substring(1), H.substring(1) + "_",
                "++" + H.substring(2), "+ " + H.substring(2), "\u001c" + H.substring(1), "\u0000" + H.substring(1),
                "\uff41" + H.substring(1), "0x__" + H.substring(4));
    }

    /** 마지막 단계 int(hex, 16) 이 받는 모양 — 길이 32 는 이것들까지 센다 (Python 3 로 확인한 값). */
    @ParameterizedTest
    @MethodSource("intAccepts")
    void accepts_what_python_int_accepts(String raw) {
        assertThat(PythonUuid.parse(raw).toString()).endsWith("11-2222-3333-4444-555555555555");
    }

    @ParameterizedTest
    @MethodSource("intRejects")
    void rejects_what_python_int_rejects(String raw) {
        assertThatThrownBy(() -> PythonUuid.parse(raw)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "garbage", "1-1-1-1-1", "11111111-2222-3333-4444-55555555555", "zzzzzzzz-2222-3333-4444-555555555555"})
    void rejects_what_python_rejects(String raw) {
        assertThatThrownBy(() -> PythonUuid.parse(raw)).isInstanceOf(IllegalArgumentException.class);
    }
}
