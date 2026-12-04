package com.dundunjigi.be.support.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.support.recording.Recordings.Mode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordingsTest {

    @TempDir Path root;

    private static <T> T never() {
        throw new AssertionError("불리면 안 된다");
    }

    private void record(Object input, String answer) {
        Recording r = Recording.open(root, "a.Some", "method", Mode.PYTHON);
        r.answer("call", input, () -> answer, RecordingsTest::never);
        r.close(true);
    }

    private Recording replay() {
        return Recording.open(root, "a.Some", "method", Mode.REPLAY);
    }

    private String file() throws IOException {
        return Files.readString(root.resolve("a.Some.json"), StandardCharsets.UTF_8);
    }

    @Test
    void replaysWhatPythonSaid() {
        record(Map.of("n", 1), "python");

        Recording r = replay();
        assertThat(r.answer("call", Map.of("n", 1), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("python");
        r.close(true);
    }

    @Test
    void uuidsInInputsDoNotMatter() {
        record(Map.of("id", UUID.randomUUID().toString()), "ok");

        Recording r = replay();
        r.answer("call", Map.of("id", UUID.randomUUID().toString()), RecordingsTest::never, RecordingsTest::never);
        r.close(true);
    }

    @Test
    void timestampsNearTheSessionClockDoNotMatter() throws IOException {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        record(Map.of("at", now.plusNanos(123_456_000).toString(), "sql", "x '" + now.plusMillis(7) + "' y"), "ok");
        assertThat(file()).contains("<now>").contains("x '<now>' y");

        Recording r = replay();
        String later = OffsetDateTime.ofInstant(now.plusSeconds(60).plusMillis(5), ZoneOffset.ofHours(9)).toString();
        r.answer("call", Map.of("at", later, "sql", "x '" + now.plusSeconds(2).plusMillis(1) + "' y"),
                RecordingsTest::never, RecordingsTest::never);
        r.close(true);
    }

    @Test
    void otherTimestampsAreComparedExactly() {
        record(Map.of("at", "2020-01-01T00:00:00.123456Z"), "ok");
        assertThatThrownBy(() -> replay().answer("call", Map.of("at", "2020-01-01T00:00:00.123457Z"),
                RecordingsTest::never, RecordingsTest::never)).isInstanceOf(AssertionError.class);

        // 지금 근처라도 소수 자리가 셋 미만이면 시험이 고른 값이다
        Instant whole = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        record(Map.of("at", whole.toString()), "ok");
        assertThatThrownBy(() -> replay().answer("call", Map.of("at", whole.plusSeconds(1).toString()),
                RecordingsTest::never, RecordingsTest::never)).isInstanceOf(AssertionError.class);

        // 5분 밖
        Instant far = whole.minus(Duration.ofMinutes(6)).plusMillis(1);
        record(Map.of("at", far.toString()), "ok");
        assertThatThrownBy(() -> replay().answer("call", Map.of("at", far.plusMillis(1).toString()),
                RecordingsTest::never, RecordingsTest::never)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aDifferentInputFails() {
        record(Map.of("n", 1), "ok");

        Recording r = replay();
        assertThatThrownBy(() -> r.answer("call", Map.of("n", 2), RecordingsTest::never, RecordingsTest::never))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void aDifferentLabelFails() {
        record(Map.of(), "ok");

        assertThatThrownBy(() -> replay().answer("other", Map.of(), RecordingsTest::never, RecordingsTest::never))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void aCallBeyondTheRecordingFails() {
        record(Map.of(), "ok");

        Recording r = replay();
        r.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never);
        assertThatThrownBy(() -> r.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void aMissingRecordingFails() {
        Recording r = Recording.open(root, "a.Some", "other", Mode.REPLAY);
        assertThatThrownBy(() -> r.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never))
                .isInstanceOf(AssertionError.class).hasMessageContaining("녹화");
    }

    @Test
    void anUnusedRecordedCallFails() {
        record(Map.of(), "ok");

        Recording r = replay();
        assertThatThrownBy(() -> r.close(true)).isInstanceOf(AssertionError.class);
    }

    @Test
    void aFailedTestWritesNothing() {
        Recording r = Recording.open(root, "a.Some", "method", Mode.PYTHON);
        r.answer("call", Map.of(), () -> "x", RecordingsTest::never);
        r.close(false);

        assertThat(root.resolve("a.Some.json")).doesNotExist();
    }

    @Test
    void aPassedSessionWithoutCallsRemovesItsKey() throws IOException {
        record(Map.of(), "ok");
        Recording other = Recording.open(root, "a.Some", "second", Mode.PYTHON);
        other.answer("call", Map.of(), () -> "kept", RecordingsTest::never);
        other.close(true);

        Recording.open(root, "a.Some", "method", Mode.UPDATE).close(true);

        assertThat(file()).doesNotContain("\"method\"").contains("\"second\"");
    }

    @Test
    void updateModeRecordsJavaAndKeepsOtherKeys() {
        record(Map.of(), "python");
        Recording other = Recording.open(root, "a.Some", "second", Mode.UPDATE);
        other.answer("call", Map.of(), RecordingsTest::never, () -> "java");
        other.close(true);

        Recording first = replay();
        assertThat(first.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("python");
        Recording second = Recording.open(root, "a.Some", "second", Mode.REPLAY);
        assertThat(second.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("java");
    }

    @Test
    void aSessionThatOnlyReadNeverTouchesItsKey() throws IOException {
        Recording p = Recording.open(root, "a.Some", "method", Mode.PYTHON);
        p.pythonOnly("table", Map.of(), () -> "one");
        p.pythonOnly("table", Map.of(), () -> "two");
        p.close(true);
        String before = file();

        // 하나만 읽고 끝나도 덮어쓰거나 지우지 않는다
        Recording u = Recording.open(root, "a.Some", "method", Mode.UPDATE);
        assertThat(u.pythonOnly("table", Map.of(), RecordingsTest::never).asString()).isEqualTo("one");
        u.close(true);

        assertThat(file()).isEqualTo(before);
    }

    @Test
    void updateModeKeepsPythonOnlyAnswersNextToNewJavaOnes() {
        Recording p = Recording.open(root, "a.Some", "method", Mode.PYTHON);
        p.pythonOnly("table", Map.of(), () -> "table");
        p.answer("call", Map.of(), () -> "python", RecordingsTest::never);
        p.close(true);

        // 갱신하면서 앞에 호출이 하나 늘어도 계산 표는 찾아 읽는다
        Recording u = Recording.open(root, "a.Some", "method", Mode.UPDATE);
        u.answer("new", Map.of(), RecordingsTest::never, () -> "added");
        u.pythonOnly("table", Map.of(), RecordingsTest::never);
        u.answer("call", Map.of(), RecordingsTest::never, () -> "java");
        u.close(true);

        Recording r = replay();
        assertThat(r.answer("new", Map.of(), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("added");
        assertThat(r.pythonOnly("table", Map.of(), RecordingsTest::never).asString()).isEqualTo("table");
        assertThat(r.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("java");
        r.close(true);
    }

    @Test
    void filesAreSortedWithLfAndKeepLoneSurrogates() throws IOException {
        for (String key : new String[] {"b", "a"}) {
            Recording r = Recording.open(root, "a.Some", key, Mode.PYTHON);
            r.answer("call", Map.of("s", "x\ud800y"), () -> "한글 \udc00 😀", RecordingsTest::never);
            r.close(true);
        }

        String text = file();
        assertThat(text).doesNotContain("\r").endsWith("}\n").contains("한글");
        assertThat(text.indexOf("\"a\"")).isLessThan(text.indexOf("\"b\""));
        Recording r = Recording.open(root, "a.Some", "a", Mode.REPLAY);
        assertThat(r.answer("call", Map.of("s", "x\ud800y"), RecordingsTest::never, RecordingsTest::never).asString())
                .isEqualTo("한글 \udc00 😀");
    }

    @Test
    void replayStartsAtTheRecordedInstant() {
        Instant before = Instant.now();
        record(Map.of(), "ok");

        Recording r = replay();
        assertThat(Duration.between(before, r.at()).abs()).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void theReplayClockRunsFromTheRecordedInstant() throws IOException {
        Files.writeString(root.resolve("a.Some.json"),
                "{\"method\":{\"at\":\"2020-03-01T00:00:00Z\",\"calls\":[]}}");

        assertThat(Duration.between(Instant.parse("2020-03-01T00:00:00Z"), replay().now()).abs())
                .isLessThan(Duration.ofSeconds(5));
    }
}
