package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.feedback.LongFeedbackTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.service.insight.FeedbackLongWorkerService;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.support.PythonBackendImage;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import com.dundunjigi.be.support.recording.ReplayClockConfig;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.WorkerLoop;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Java {@code feedback.long} 이 Python 정본({@code backend/app/worker/jobs/feedback_long.py})과 <b>같은 입력에 같은 결과</b>를
 * 내는지 본다 — 작업 결과(raise 여부 · task result) · AI 에 보낸 요청 · {@code long_term_feedbacks} 행과 근거 링크.
 *
 * <p>Java 는 사례마다 사용자 B 를 넣어 큐로 돌린다(claim → {@link WorkerLoop#processOne}). Python 의 답은 녹화한 것을
 * 읽는다 ({@link Recordings#answer}). 녹화할 때({@code -Precordings=python})는 같은 데이터의 사용자 A 를 넣어 Python 이
 * {@code run_inline} 으로 돌린다 ({@code src/test/resources/worker/python_long_feedback.py}).
 * 사례마다 기대하는 모양(쓰기 · 삭제 · 예외, 행 수)도 확인한다 — 양쪽이 같이 실패해 비교가 비는 일이 없게 한다.
 */
@ExtendWith(RecordingExtension.class)
@Import(ReplayClockConfig.class)
class FeedbackLongParityTest extends IntegrationTest {

    private static final String NICKNAME = "flp-parity";
    private static final String START = "2026-08-01";
    private static final String END = "2026-08-07";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** {@code HttpAiClient} 와 같은 설정 — JSON 실수는 BigDecimal 로 읽는다. */
    private static final JsonMapper AI_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static final List<Case> CASES = new ArrayList<>();
    /** {@code -Precordings=python} 일 때만 채운다. */
    private static final Map<Integer, Map<String, Object>> PYTHON = new HashMap<>();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired FeedbackLongWorkerService service;

    private final QueueProperties props = new QueueProperties(0.05, 3, 30, 120, 1, "");

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc) {
        AlembicPostgres.ensureStarted(); // 스키마가 생긴 뒤에 Python 이 붙는다
        CASES.clear();
        PYTHON.clear();
        buildCases();
        boolean python = Recordings.mode() == Recordings.Mode.PYTHON;
        for (Case c : CASES) {
            if (python) {
                c.userA = c.seed(jdbc);
            }
            c.userB = c.seed(jdbc);
        }
        if (python) {
            runPython();
        }
    }

    private static void runPython() {
        List<Map<String, Object>> input = new ArrayList<>();
        for (Case c : CASES) {
            input.add(Map.of("id", c.id, "payload", c.payload(c.userA), "ai", c.ai));
        }
        byte[] payload = JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8);
        try (GenericContainer<?> python = new GenericContainer<>(PythonBackendImage.get())
                .withNetwork(AlembicPostgres.network())
                .withCopyToContainer(Transferable.of(payload), "/work/cases.json")
                .withCopyToContainer(MountableFile.forClasspathResource("worker/python_long_feedback.py"),
                        "/work/python_long_feedback.py")
                .withEnv("DB_URL", "db:5432/" + AlembicPostgres.databaseName())
                .withEnv("DB_USER", AlembicPostgres.username())
                .withEnv("DB_PASSWORD", AlembicPostgres.password())
                .withEnv("STORAGE_TYPE", "local")
                .withEnv("LOCAL_STORAGE_BASE_URL", "http://api:8000/media")
                .withEnv("PYTHONPATH", "/srv")
                .withCommand("python", "/work/python_long_feedback.py", "/work/cases.json")
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(5)))) {
            python.start(); // 0 이 아닌 코드로 끝나면 여기서 예외
            for (String line : python.getLogs(OutputFrame.OutputType.STDOUT).split("\n")) {
                if (line.startsWith("PARITY ")) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> row = JSON.readValue(line.substring("PARITY ".length()).strip(), Map.class);
                    PYTHON.put(((Number) row.get("id")).intValue(), row);
                }
            }
        }
    }

    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        jdbc.update("delete from task_queue");
        jdbc.update("delete from users where nickname = ?", NICKNAME);
    }

    @Test
    void pythonAnsweredEveryCase() {
        assertThat(CASES).isNotEmpty();
        assertPythonAnsweredEveryCase();
    }

    @Test
    void javaMatchesPythonOnEveryCase(@TempDir Path tmp) {
        assertThat(CASES).isNotEmpty();
        assertPythonAnsweredEveryCase();
        Heartbeat heartbeat = new Heartbeat(tmp.resolve("worker-heartbeat"));
        SoftAssertions soft = new SoftAssertions();
        for (Case c : CASES) {
            compare(soft, c, heartbeat);
        }
        soft.assertAll();
    }

    private static void assertPythonAnsweredEveryCase() {
        JsonNode answered = Recordings.answer("python answered", Map.of("cases", CASES.size()), PYTHON::size,
                CASES::size);
        assertThat(answered.asInt()).isEqualTo(CASES.size());
    }

    // ─────────────────────────── 비교 ───────────────────────────

    @SuppressWarnings("unchecked")
    private void compare(SoftAssertions soft, Case c, Heartbeat heartbeat) {
        String label = "case " + c.id + " " + c.name;
        FakeAi ai = new FakeAi(c.ai);

        // Java: 사용자 B 의 작업을 큐로 돌린다
        jdbc.update("delete from task_queue");
        jdbc.update("insert into task_queue (id, type, payload) values (gen_random_uuid(), ?, ?::jsonb)",
                LongFeedbackTask.TYPE, JSON.writeValueAsString(c.payload(c.userB)));
        Lease lease = queue.claim(Set.of(LongFeedbackTask.TYPE)).orElseThrow();
        Object javaResult = null;
        RuntimeException javaError = null;
        try {
            new WorkerLoop(queue, ai, new JobRegistry(List.of(new FeedbackLongJob(service))), props, heartbeat)
                    .processOne(lease);
            String result = jdbc.queryForObject("select result::text from task_queue where id = ?", String.class,
                    lease.task().id());
            javaResult = JSON.readValue(result, Object.class);
        } catch (RuntimeException e) {
            javaError = e;
        }

        // Python 쪽(사용자 A)의 값 — 녹화에서 읽는다. 갱신(UPDATE)이면 같은 모양을 B 에서 만든다
        Map<String, Object> javaSide = new LinkedHashMap<>();
        javaSide.put("outcome", javaError != null ? Map.of("raised", javaError.getClass().getSimpleName())
                : result(maskId(javaResult)));
        javaSide.put("request", withoutUserId(ai.call));
        javaSide.put("rows", rows(c, c.userB));
        javaSide.put("links", links(c.userB));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", c.name);
        input.put("ai", c.ai);
        input.put("payload", c.payload(c.userB));
        Map<String, Object> py = (Map<String, Object>) JSON.readValue(
                Recordings.answer(label, input, () -> pythonSide(c), () -> javaSide).toString(), Map.class);

        // outcome
        Map<String, Object> pyOutcome = (Map<String, Object>) py.get("outcome");
        boolean pyRaised = pyOutcome.containsKey("raised");
        soft.assertThat(pyRaised).as("%s python outcome %s", label, pyOutcome)
                .isEqualTo(c.expect == Expect.RAISES);
        soft.assertThat(javaError != null).as("%s java raised (%s), python outcome %s", label,
                javaError == null ? null : javaError.getClass().getSimpleName(), pyOutcome).isEqualTo(pyRaised);
        if (!pyRaised) {
            soft.assertThat(pyOutcome.get("result") != null).as("%s python wrote a result", label)
                    .isEqualTo(c.expect == Expect.WRITES);
            if (javaError == null) {
                soft.assertThat(tree(maskId(javaResult))).as("%s result", label)
                        .isEqualTo(tree(pyOutcome.get("result")));
            }
        }

        // AI 요청 — userId 는 각자 값이다
        soft.assertThat(py.get("request") != null).as("%s python called AI", label).isEqualTo(c.callsAi);
        soft.assertThat(tree(withoutUserId(ai.call))).as("%s request", label).isEqualTo(tree(py.get("request")));
        if (ai.call != null) {
            soft.assertThat(ai.call.get("userId")).as("%s request userId", label).isEqualTo(c.userB.toString());
        }
        if (c.expectedStage != null) {
            soft.assertThat(ai.call).as("%s stage", label).containsEntry("stage", c.expectedStage);
        }

        // 행 · 근거 링크
        List<List<String>> pyRows = (List<List<String>>) py.get("rows");
        soft.assertThat(pyRows).as("%s python row count", label).hasSize(c.expectedRows);
        soft.assertThat(rows(c, c.userB)).as("%s rows", label).isEqualTo(pyRows);
        soft.assertThat(links(c.userB)).as("%s source links", label).isEqualTo(py.get("links"));
    }

    /** 녹화할 때 Python 이 돌린 사용자 A 의 값. 사용자 · 행 id 는 지운다. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> pythonSide(Case c) {
        Map<String, Object> py = PYTHON.get(c.id);
        Map<String, Object> outcome = (Map<String, Object>) py.get("outcome");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome.containsKey("raised") ? outcome : result(maskId(outcome.get("result"))));
        out.put("request", withoutUserId((Map<String, Object>) py.get("request")));
        out.put("rows", rows(c, c.userA));
        out.put("links", links(c.userA));
        return out;
    }

    /** {@code {"result": …}}. 결과가 null(삭제)이어도 키를 남긴다. */
    private static Map<String, Object> result(Object result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("result", result);
        return out;
    }

    private static JsonNode tree(Object value) {
        return JSON.readTree(JSON.writeValueAsString(value));
    }

    @SuppressWarnings("unchecked")
    private static Object maskId(Object result) {
        if (result == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) result);
        if (copy.get("longTermFeedbackId") != null) {
            copy.put("longTermFeedbackId", "<id>");
        }
        return copy;
    }

    private static Map<String, Object> withoutUserId(Map<String, Object> request) {
        if (request == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>(request);
        copy.remove("userId");
        return copy;
    }

    private List<List<String>> rows(Case c, UUID user) {
        return jdbc.query("select period_type::text, period_start::text, period_end::text, trend_summary,"
                        + " recommendation, chart_data::text, model_version, safety_status::text,"
                        + " (created_at < '2021-01-01Z'), (updated_at > '2021-01-01Z'), id::text"
                        + " from long_term_feedbacks where user_id = ? order by period_type, period_start",
                (rs, i) -> {
                    List<String> row = new ArrayList<>();
                    for (int column = 1; column <= 10; column++) {
                        row.add(rs.getString(column));
                    }
                    row.add(c.existingIds.get(user).contains(UUID.fromString(rs.getString(11))) ? "kept" : "new");
                    return row;
                }, user);
    }

    private List<String> links(UUID user) {
        return jdbc.query("select l.period_start::text, d.feedback_date::text from long_term_feedback_sources s"
                        + " join long_term_feedbacks l on l.id = s.long_term_feedback_id"
                        + " join daily_feedbacks d on d.id = s.daily_feedback_id where l.user_id = ?"
                        + " order by l.period_start, d.feedback_date",
                (rs, i) -> rs.getString(1) + " <- " + rs.getString(2), user);
    }

    /** 사례의 응답 JSON 을 {@code HttpAiClient} 처럼 읽어 돌려주거나 정해진 예외를 던진다. */
    static final class FakeAi implements AiClient {
        private final Map<String, Object> ai;
        Map<String, Object> call;

        FakeAi(Map<String, Object> ai) {
            this.ai = ai;
        }

        @Override
        public Map<String, Object> analyzeMeal(Map<String, Object> request) {
            throw new UnsupportedOperationException("analyzeMeal");
        }

        @Override
        @SuppressWarnings("unchecked")
        public Map<String, Object> longFeedback(Map<String, Object> request) {
            call = new LinkedHashMap<>(request);
            if (ai.containsKey("error")) {
                throw new AiUnavailableException("boom");
            }
            return AI_JSON.readValue((String) ai.get("response"), Map.class);
        }
    }

    // ─────────────────────────── 사례 ───────────────────────────

    /** 사례가 끝나는 모양 — 행을 쓴다 · AI 없이 지운다 · 예외. */
    private enum Expect { WRITES, DELETES, RAISES }

    private record Meal(String eatenAt, String stage, String quantity, String quality, String satiety,
                        boolean deleted) {}

    private record Daily(String date, String summary, String safety) {}

    private static final class Case {
        final int id = CASES.size();
        final String name;
        final String periodType;
        final String periodStart;
        final List<Meal> meals = new ArrayList<>();
        final List<Daily> dailies = new ArrayList<>();
        final List<String> existing = new ArrayList<>();
        final Map<UUID, List<UUID>> existingIds = new HashMap<>();
        Map<String, Object> ai;
        Expect expect;
        boolean callsAi;
        int expectedRows;
        String expectedStage;
        UUID userA;
        UUID userB;

        Case(String name, String periodType, String periodStart) {
            this.name = name;
            this.periodType = periodType;
            this.periodStart = periodStart;
        }

        Case meal(String eatenAt, String stage, String quantity, String quality, String satiety) {
            meals.add(new Meal(eatenAt, stage, quantity, quality, satiety, false));
            return this;
        }

        Case meal(String eatenAt) {
            return meal(eatenAt, "MAINTENANCE", "80", "70", "60");
        }

        Case deletedMeal(String eatenAt) {
            meals.add(new Meal(eatenAt, "INITIAL", "10", "10", "10", true));
            return this;
        }

        /** 08-01 부터 점수 있는 날을 하루에 한 끼씩. */
        Case days(int count) {
            for (int day = 1; day <= count; day++) {
                meal("2026-08-0" + day + "T12:00:00+09:00");
            }
            return this;
        }

        Case daily(String date, String summary, String safety) {
            dailies.add(new Daily(date, summary, safety));
            return this;
        }

        Case daily(String date) {
            return daily(date, "하루 " + date, "SAFE");
        }

        Case existing(String start) {
            existing.add(start);
            return this;
        }

        Case stage(String stage) {
            expectedStage = stage;
            return this;
        }

        void writes(String responseJson, int rows) {
            add(Map.of("response", responseJson), Expect.WRITES, true, rows);
        }

        void raises(String responseJson, int rows) {
            add(Map.of("response", responseJson), Expect.RAISES, true, rows);
        }

        /** AI 를 부르지 않는 사례. 응답은 쓰이지 않는다. */
        void insufficient(int rows) {
            add(Map.of("response", "{}"), Expect.DELETES, false, rows);
        }

        void aiFails(int rows) {
            add(Map.of("error", true), Expect.RAISES, true, rows);
        }

        private void add(Map<String, Object> answer, Expect expected, boolean calls, int rows) {
            ai = answer;
            expect = expected;
            callsAi = calls;
            expectedRows = rows;
            CASES.add(this);
        }

        Map<String, Object> payload(UUID user) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("userId", user.toString());
            p.put("periodType", periodType);
            p.put("periodStart", periodStart);
            p.put("periodEnd", END);
            return p;
        }

        UUID seed(JdbcTemplate jdbc) {
            UUID user = UUID.randomUUID();
            jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, ?, 175, 500)",
                    user, NICKNAME);
            for (Meal m : meals) {
                UUID snapshot = UUID.randomUUID();
                UUID meal = UUID.randomUUID();
                jdbc.update("insert into medication_snapshots (id, user_id, stage) values (?, ?, ?::medication_stage)",
                        snapshot, user, m.stage());
                jdbc.update("insert into meals (id, user_id, medication_snapshot_id, meal_type, eaten_at, status,"
                                + " raw_text, deleted_at) values (?, ?, ?, 'LUNCH', ?::timestamptz, 'EVALUATED',"
                                + " 'test meal', case when ? then now() end)",
                        meal, user, snapshot, m.eatenAt(), m.deleted());
                jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score,"
                                + " quality_score, satiety_score) values (gen_random_uuid(), ?, ?::medication_stage,"
                                + " ?::numeric, ?::numeric, ?::numeric)",
                        meal, m.stage(), m.quantity(), m.quality(), m.satiety());
            }
            for (Daily d : dailies) {
                jdbc.update("insert into daily_feedbacks (id, user_id, feedback_date, summary, safety_status)"
                                + " values (gen_random_uuid(), ?, ?::date, ?, ?::safety_status)",
                        user, d.date(), d.summary(), d.safety());
            }
            List<UUID> ids = new ArrayList<>();
            for (String start : existing) {
                UUID id = UUID.randomUUID();
                jdbc.update("insert into long_term_feedbacks (id, user_id, period_type, period_start, period_end,"
                                + " trend_summary, recommendation, model_version, safety_status, created_at,"
                                + " updated_at) values (?, ?, ?::feedback_period_type, ?::date, ?::date, '옛 추세',"
                                + " '옛 제안', 'old', 'SAFE', '2020-01-01Z', '2020-01-01Z')",
                        id, user, periodType, start, END);
                jdbc.update("insert into long_term_feedback_sources (long_term_feedback_id, daily_feedback_id)"
                        + " select ?, id from daily_feedbacks where user_id = ?", id, user);
                ids.add(id);
            }
            existingIds.put(user, ids);
            return user;
        }
    }

    private static Case of(String name) {
        return new Case(name, "WEEKLY", START);
    }

    private static Case of(String name, String periodType, String periodStart) {
        return new Case(name, periodType, periodStart);
    }

    private static String q(String s) {
        return JSON.writeValueAsString(s);
    }

    /** 인자는 이미 JSON 으로 쓴 값이다. {@code trend} 가 null 이면 그 키를 넣지 않는다. */
    private static String response(String trend, String recommendation, String model, String safety) {
        List<String> fields = new ArrayList<>();
        if (trend != null) {
            fields.add("\"trendSummary\": " + trend);
        }
        fields.add("\"recommendation\": " + recommendation);
        fields.add("\"modelVersion\": " + model);
        fields.add("\"safetyStatus\": " + safety);
        return "{" + String.join(", ", fields) + "}";
    }

    private static String withSafety(String safety) {
        return response(q("추세"), q("제안"), q("stub-long-0"), safety);
    }

    private static String safe() {
        return withSafety(q("SAFE"));
    }

    private static String withTrend(String trend) {
        return response(trend, q("제안"), q("stub-long-0"), q("SAFE"));
    }

    private static void buildCases() {
        of("정상")
                .meal("2026-08-01T00:00:00+09:00")
                .meal("2026-08-03T08:00:00+09:00", "MAINTENANCE", "72", "50.50", "60")
                .meal("2026-08-03T19:00:00+09:00", "MAINTENANCE", "73", "60", "61")
                .meal("2026-08-04T12:00:00+09:00", "MAINTENANCE", "80", "70", null)
                .meal("2026-08-05T12:00:00+09:00", "MAINTENANCE", "81.50", "50.50", "62.50")
                .deletedMeal("2026-08-06T12:00:00+09:00")
                .meal("2026-08-07T23:59:59+09:00")
                .meal("2026-07-31T23:59:59+09:00")
                .meal("2026-08-08T00:00:00+09:00")
                .daily("2026-08-01")
                .daily("2026-08-02", "막힌 하루", "BLOCKED")
                .daily("2026-08-03", "검토할 하루", "REVIEW_REQUIRED")
                .daily("2026-08-05", null, "SAFE")
                .daily("2026-08-07")
                .daily("2026-07-31")
                .daily("2026-08-08")
                .writes(safe(), 1);
        of("마지막 날 단계")
                .meal("2026-08-01T12:00:00+09:00", "INITIAL", "80", "70", "60")
                .meal("2026-08-02T12:00:00+09:00", "INITIAL", "80", "70", "60")
                .meal("2026-08-03T08:00:00+09:00", "INITIAL", "80", "70", "60")
                .meal("2026-08-03T20:00:00+09:00", "TITRATION", "80", "70", "60")
                .meal("2026-08-03T22:00:00+09:00", "MAINTENANCE", "80", "70", "60")
                .stage("MAINTENANCE")
                .writes(safe(), 1);
        of("데이터 부족 + 같은 창 행").days(2).daily("2026-08-02")
                .existing(START).existing("2026-07-25").insufficient(1);
        of("데이터 부족 + 행 없음", "MONTHLY", "2026-07-11").insufficient(0);
        of("세 축 빠진 날 때문에 부족").days(2)
                .meal("2026-08-03T12:00:00+09:00", "MAINTENANCE", "80", null, "60")
                .existing(START).insufficient(0);
        of("재생성").days(3).daily("2026-08-02").existing(START).writes(safe(), 1);
        of("근거 없음").days(3).existing(START).writes(safe(), 1);
        of("ALL", "ALL", "1970-01-01")
                .meal("2025-01-15T12:00:00+09:00")
                .meal("2026-03-01T12:00:00+09:00")
                .meal("2026-08-07T12:00:00+09:00")
                .daily("2024-12-31")
                .daily("2025-01-15")
                .daily("2026-08-08")
                .writes(safe(), 1);
        of("BLOCKED 응답").days(3).writes(withSafety(q("BLOCKED")), 1);
        of("REVIEW_REQUIRED 응답").days(3).writes(withSafety(q("REVIEW_REQUIRED")), 1);
        of("모르는 safetyStatus").days(3).daily("2026-08-02").existing(START).raises(withSafety(q("safe")), 1);
        of("trendSummary 없음").days(3).raises(withTrend(null), 0);
        of("trendSummary null").days(3).writes(withTrend("null"), 1);
        of("trendSummary 숫자").days(3).writes(withTrend("5"), 1);
        of("trendSummary 불리언").days(3).writes(withTrend("true"), 1);
        // JSON 실수 — Python 은 float 로 읽고 Postgres 가 float8 글자로 바꿔 넣는다
        of("trendSummary 실수 · 끝자리 0").days(3).writes(withTrend("1.50"), 1);
        of("문장 · 모델 칸의 지수 실수").days(3)
                .writes(response("100.0", "1e20", "1.5e-7", q("SAFE")), 1);
        of("문장 칸의 큰 실수 · 긴 실수").days(3)
                .writes(response("1e999", "0.1000000000000000000001", q("m"), q("SAFE")), 1);
        of("recommendation 객체").days(3).raises(response(q("추세"), "{\"a\":1}", q("m"), q("SAFE")), 0);
        of("modelVersion 65자").days(3).raises(response(q("추세"), q("제안"), q("v".repeat(65)), q("SAFE")), 0);
        of("AI 실패").days(3).daily("2026-08-02").existing(START).aiFails(1);
    }
}
