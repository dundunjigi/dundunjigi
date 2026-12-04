package com.dundunjigi.be.support.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.support.recording.Recordings.Mode;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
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

        // 지금 근처라도 소수 자리가 없으면 시험이 고른 값이다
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
    void aShortFractionNearNowDoesNotMatterEither() throws IOException {
        // 끝의 0 을 지우는 직렬화라 지금 시각의 소수 자리는 1~9 어느 것이든 나온다
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        record(Map.of("at", now.toString().replace("Z", ".5Z")), "ok");
        assertThat(file()).contains("<now>");

        Recording r = replay();
        r.answer("call", Map.of("at", now.plusSeconds(1).toString().replace("Z", ".12+00:00")),
                RecordingsTest::never, RecordingsTest::never);
        r.close(true);
    }

    @Test
    void aSessionWithoutItsOwnEntryRunsOnTheClassClock() throws IOException {
        Instant recordedAt = Instant.parse("2020-03-01T00:00:00Z");
        Files.writeString(root.resolve("a.Some.json"),
                "{\"(class)\":{\"at\":\"" + recordedAt + "\",\"calls\":[]},"
                        + "\"own\":{\"at\":\"2021-05-01T00:00:00Z\",\"calls\":[]}}");
        Recording cls = Recording.open(root, "a.Some", "(class)", Mode.REPLAY);
        Recording bare = Recording.open(root, "a.Some", "method", Mode.REPLAY, cls);
        // 바깥 클래스의 시계는 녹화가 없는 안쪽 클래스를 거쳐서도 이어진다
        Recording inner = Recording.open(root, "a.Some$Inner", "(class)", Mode.REPLAY, cls);
        Recording innerTest = Recording.open(root, "a.Some$Inner", "method", Mode.REPLAY, inner);
        Recording own = Recording.open(root, "a.Some", "own", Mode.REPLAY, cls);

        for (Recording r : List.of(bare, inner, innerTest)) {
            assertThat(r.at()).isEqualTo(recordedAt);
            assertThat(Duration.between(recordedAt, r.now()).abs()).isLessThan(Duration.ofSeconds(5));
        }
        assertThat(own.at()).isEqualTo(Instant.parse("2021-05-01T00:00:00Z"));
        assertThatThrownBy(() -> bare.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never))
                .isInstanceOf(AssertionError.class).hasMessageContaining("녹화");
        innerTest.close(true);
        cls.close(true);
    }

    @Test
    void aWritingTestLeavesAClassEntryForTheSeedingDate() throws IOException {
        Recording cls = Recording.open(root, "a.Some", "(class)", Mode.PYTHON);
        Recording inner = Recording.open(root, "a.Some$Inner", "(class)", Mode.PYTHON, cls);
        Recording test = Recording.open(root, "a.Some$Inner", "method", Mode.PYTHON, inner);
        test.answer("call", Map.of(), () -> "x", RecordingsTest::never);
        test.close(true);
        inner.close(true);
        cls.close(true);

        assertThat(file()).contains("\"(class)\"").contains(cls.at().toString());
        assertThat(Files.readString(root.resolve("a.Some$Inner.json"))).contains("\"(class)\"");
        Recording replayed = Recording.open(root, "a.Some", "(class)", Mode.REPLAY);
        assertThat(replayed.at()).isEqualTo(cls.at());
        replayed.close(true);

        // 아무 테스트도 적지 않는 갱신(하나만 돌린 경우 등)은 그 항목을 지우지 않는다
        String before = file();
        Recording.open(root, "a.Some", "(class)", Mode.UPDATE).close(true);
        assertThat(file()).isEqualTo(before);
    }

    @Test
    void aFailedTestAsksForNoClassEntry() {
        Recording cls = Recording.open(root, "a.Some", "(class)", Mode.PYTHON);
        Recording test = Recording.open(root, "a.Some", "method", Mode.PYTHON, cls);
        test.answer("call", Map.of(), () -> "x", RecordingsTest::never);
        test.close(false);
        cls.close(true);

        assertThat(root.resolve("a.Some.json")).doesNotExist();
    }

    @Test
    void decimalsStayExact() throws IOException {
        List<BigDecimal> values =
                List.of(new BigDecimal("1.50"), new BigDecimal("0.1000000000000000000001"), new BigDecimal("70.0"));
        assertThat(Recordings.tree(values).toString()).isEqualTo("[1.50,0.1000000000000000000001,70.0]");

        Recording p = Recording.open(root, "a.Some", "method", Mode.PYTHON);
        p.answer("call", Map.of(), () -> values, RecordingsTest::never);
        p.close(true);
        // 다른 키를 적으며 파일을 다시 읽고 써도 그대로다
        Recording other = Recording.open(root, "a.Some", "second", Mode.PYTHON);
        other.answer("call", Map.of(), () -> 1, RecordingsTest::never);
        other.close(true);

        Recording r = replay();
        assertThat(r.answer("call", Map.of(), RecordingsTest::never, RecordingsTest::never).toString())
                .isEqualTo("[1.50,0.1000000000000000000001,70.0]");
    }

    @Test
    void savingLeavesNoTemporaryFile() throws IOException {
        record(Map.of(), "one");
        record(Map.of(), "two");

        try (Stream<Path> files = Files.list(root)) {
            assertThat(files.map(p -> p.getFileName().toString())).containsExactly("a.Some.json");
        }
    }

    @Test
    void recordingFromTheWrongDirectoryFails() {
        Path wrong = root.resolve("src/test/resources/recordings");

        for (Mode mode : new Mode[] {Mode.PYTHON, Mode.UPDATE}) {
            assertThatThrownBy(() -> Recording.open(wrong, "a.Some", "method", mode))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("작업 폴더");
        }
        Recording.open(wrong, "a.Some", "method", Mode.REPLAY).close(true);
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
