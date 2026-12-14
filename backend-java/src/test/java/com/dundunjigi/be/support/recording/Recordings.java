package com.dundunjigi.be.support.recording;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Supplier;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 녹화한 Python 의 답을 재생하는 입구. 세션은 {@link RecordingExtension} 이 연다.
 *
 * <p>녹화 파일은 {@code src/test/resources/recordings/} 에 커밋한다. Python BE 를 돌려 한 번 만들었고 다시 만들 수 없다.
 * 모드는 {@code -Precordings=replay|update} (기본 replay). CI(환경변수 {@code CI=true})에서는 update 를 거부한다.
 */
public final class Recordings {

    public enum Mode { REPLAY, UPDATE }

    /** 소수는 BigDecimal 로 읽고 끝의 0 도 지우지 않는다 — 녹화한 값이 자릿수까지 그대로여야 한다. */
    static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private static final Path ROOT = Path.of("src/test/resources/recordings");
    private static final String CLASS_KEY = "(class)";

    /** 클래스 세션({@code @BeforeAll} 용). {@code @Nested} 때문에 겹칠 수 있다. */
    private static final Deque<Recording> classSessions = new ArrayDeque<>();

    private static volatile Recording testSession;
    private static volatile Recording classSession;

    private Recordings() {}

    public static Mode mode() {
        return mode(System.getProperty("recordings", "replay"), System.getenv("CI"));
    }

    static Mode mode(String property, String ci) {
        Mode mode = Mode.valueOf(property.toUpperCase(Locale.ROOT));
        if (mode == Mode.UPDATE && "true".equals(ci)) {
            // CI 의 갱신은 아무것도 비교하지 않고 통과한다
            throw new IllegalStateException("CI 에서는 녹화를 갱신하지 않는다 (-Precordings=update)");
        }
        return mode;
    }

    /** REPLAY 는 녹화한 답. UPDATE 는 {@code java} 의 답이고 그것을 녹화에 적는다. */
    public static JsonNode answer(String label, Object input, Supplier<?> java) {
        return current().answer(label, input, java);
    }

    /** Java 로 갱신하지 않는 녹화(계산 표 · 의도된 차이). 어느 모드에서나 녹화를 읽는다. */
    public static JsonNode recorded(String label, Object input) {
        return current().recorded(label, input);
    }

    /** 직렬화해 다시 읽은 트리. 녹화에서 읽은 값과 같은 모양이 된다. */
    public static JsonNode tree(Object value) {
        return MAPPER.readTree(MAPPER.writeValueAsString(value));
    }

    /** 앱과 테스트의 "지금". 재생 중이면 지금 세션이 녹화한 시각에서 흐른다. */
    public static Clock clock() {
        return new SessionClock(ZoneOffset.UTC);
    }

    public static LocalDate todayKst() {
        return LocalDate.now(clock().withZone(ZoneId.of("Asia/Seoul")));
    }

    /** SQL 에서 {@code now()} 자리에 넣는 세션 시계의 지금. */
    public static String sqlNow() {
        return "timestamptz '" + clock().instant() + "'";
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static synchronized Recording openClass(String file) {
        Recording session = Recording.open(ROOT, file, CLASS_KEY, mode(), classSessions.peek());
        classSessions.push(session);
        classSession = session;
        return session;
    }

    static synchronized void closeClass(Recording session, boolean passed) {
        classSessions.remove(session);
        classSession = classSessions.peek();
        session.close(passed);
    }

    static synchronized Recording openTest(String file, String key) {
        testSession = Recording.open(ROOT, file, key, mode(), classSessions.peek());
        return testSession;
    }

    static synchronized void closeTest(Recording session, boolean passed) {
        testSession = null;
        session.close(passed);
    }

    /** 지금 답하는 세션의 "파일 키". 확장의 배선을 확인하는 데 쓴다. */
    static String currentSession() {
        return current().name();
    }

    private static Recording active() {
        Recording test = testSession;
        return test != null ? test : classSession;
    }

    private static Recording current() {
        Recording session = active();
        if (session == null) {
            throw new IllegalStateException("RecordingExtension 이 없다");
        }
        return session;
    }

    /** 세션이 바뀌면 따라 바뀌는 시계. Spring 빈은 한 번 만들어 여러 테스트가 같이 쓴다. */
    private static final class SessionClock extends Clock {

        private final ZoneId zone;

        private SessionClock(ZoneId zone) {
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId other) {
            return new SessionClock(other);
        }

        @Override
        public Instant instant() {
            Recording session = active();
            return session == null ? Instant.now() : session.now();
        }
    }
}
