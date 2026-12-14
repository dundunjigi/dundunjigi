package com.dundunjigi.be.support.recording;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 확장이 여는 세션의 이름과 시점. 녹화 호출은 하지 않아 파일을 만들지 않는다. */
@ExtendWith(RecordingExtension.class)
class RecordingExtensionTest {

    private static final String FILE = "support.recording.RecordingExtensionTest";

    private static String inBeforeAll;
    private String inBeforeEach;

    @BeforeAll
    static void beforeAll() {
        inBeforeAll = Recordings.currentSession();
    }

    @BeforeEach
    void beforeEach() {
        inBeforeEach = Recordings.currentSession();
    }

    @Test
    void theClassSessionIsOpenInBeforeAllAndTheTestSessionInBeforeEach() {
        assertThat(inBeforeAll).isEqualTo(FILE + " (class)");
        assertThat(inBeforeEach)
                .isEqualTo(FILE + " [method:theClassSessionIsOpenInBeforeAllAndTheTestSessionInBeforeEach()]");
    }

    @ParameterizedTest
    @ValueSource(strings = "a")
    void eachParameterizedCaseHasItsOwnKey(String ignored) {
        assertThat(inBeforeEach).isEqualTo(
                FILE + " [test-template:eachParameterizedCaseHasItsOwnKey(java.lang.String)]/[test-template-invocation:#1]");
    }

    @Test
    void theClockAndItsHelpersAgree() {
        assertThat(Duration.between(Instant.now(), Recordings.clock().instant()).abs())
                .isLessThan(Duration.ofSeconds(5));
        assertThat(Recordings.todayKst()).isEqualTo(LocalDate.now(ZoneId.of("Asia/Seoul")));
        assertThat(Recordings.sqlNow()).matches("timestamptz '\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z'");
        assertThat(Recordings.clock().withZone(ZoneId.of("Asia/Seoul")).getZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
        assertThat(Recordings.sha256(new byte[0]))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }

    @Nested
    class Inside {

        @Test
        void aNestedClassUsesItsOwnFile() {
            assertThat(Recordings.currentSession()).isEqualTo(FILE + "$Inside [method:aNestedClassUsesItsOwnFile()]");
        }
    }
}
