package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.chat.ChatReplyTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.service.chat.ChatReplyWorkerService;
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
import java.util.function.Consumer;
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
 * Java {@code chat.reply} 가 Python 정본({@code backend/app/worker/jobs/chat_reply.py})과 같은 입력에 같은 AI 요청 · 결과 ·
 * 행을 내는지 본다. Java 는 사례마다 사용자 B 를 넣어 큐로 돌린다. Python 의 답은 녹화한 것을 읽는다
 * ({@link Recordings#answer}). 녹화할 때({@code -Precordings=python})는 같은 데이터의 사용자 A 를 넣어 Python 이
 * {@code run_inline} 으로 돌린다.
 *
 * <p>오늘 끼니는 앱의 시계(재생이면 녹화한 시각)로 고르므로 끼니 시각은 {@link Recordings#sqlNow()} 에서 잰다.
 * 대화 메시지의 시각 · 만료는 DB 시각끼리만 비교되므로 DB 의 {@code now()} · {@code clock_timestamp()} 로 둔다.
 */
@ExtendWith(RecordingExtension.class)
@Import(ReplayClockConfig.class)
class ChatReplyParityTest extends IntegrationTest {

    private static final String NICKNAME = "crp-parity";
    private static final String FOOD = "CRP_FOOD";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonMapper AI_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static final List<Case> CASES = new ArrayList<>();
    /** {@code -Precordings=python} 일 때만 채운다. */
    private static final Map<Integer, Map<String, Object>> PYTHON = new HashMap<>();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired ChatReplyWorkerService service;

    private final QueueProperties props = new QueueProperties(0.05, 3, 30, 120, 1, "");

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc) {
        AlembicPostgres.ensureStarted();
        CASES.clear();
        PYTHON.clear();
        jdbc.update("insert into food_refs (id, name, category, serving_size, calories, protein_g, fat_g,"
                + " carbohydrate_g, fiber_g, sodium_mg, dataset_version)"
                + " values (?, '비교두부', 'GENERAL'::food_category, 100, 50, 3, 1.5, 4, 0.5, 600, 'test')", FOOD);
        buildCases();
        boolean python = Recordings.mode() == Recordings.Mode.PYTHON;
        for (Case c : CASES) {
            if (python) {
                c.a = c.seed(jdbc);
            }
            c.b = c.seed(jdbc);
        }
        if (python) {
            runPython();
        }
    }

    private static void runPython() {
        List<Map<String, Object>> input = new ArrayList<>();
        for (Case c : CASES) {
            input.add(Map.of("id", c.id, "payload", Map.of("messageId", c.a.reply.toString()),
                    "attempts", c.attempts, "ai", c.ai, "expired", c.expired));
        }
        byte[] payload = JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8);
        try (GenericContainer<?> python = new GenericContainer<>(PythonBackendImage.get())
                .withNetwork(AlembicPostgres.network())
                .withCopyToContainer(Transferable.of(payload), "/work/cases.json")
                .withCopyToContainer(MountableFile.forClasspathResource("worker/python_chat_reply.py"),
                        "/work/python_chat_reply.py")
                .withEnv("DB_URL", "db:5432/" + AlembicPostgres.databaseName())
                .withEnv("DB_USER", AlembicPostgres.username())
                .withEnv("DB_PASSWORD", AlembicPostgres.password())
                .withEnv("STORAGE_TYPE", "local")
                .withEnv("LOCAL_STORAGE_BASE_URL", "http://api:8000/media")
                .withEnv("PYTHONPATH", "/srv")
                .withCommand("python", "/work/python_chat_reply.py", "/work/cases.json")
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(5)))) {
            python.start();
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
        jdbc.update("delete from food_refs where id = ?", FOOD);
    }

    @Test
    void javaMatchesPythonOnEveryCase(@TempDir Path tmp) {
        assertThat(CASES).isNotEmpty();
        JsonNode answered = Recordings.answer("python answered", Map.of("cases", CASES.size()), PYTHON::size,
                CASES::size);
        assertThat(answered.asInt()).isEqualTo(CASES.size());
        Heartbeat heartbeat = new Heartbeat(tmp.resolve("worker-heartbeat"));
        SoftAssertions soft = new SoftAssertions();
        for (Case c : CASES) {
            // Java 는 늦게 돌므로 만료가 아닌 사례의 대화를 지금 시각으로 앞당긴다 (Python 스크립트와 같다)
            if (!c.expired) {
                jdbc.update("update chat_messages set created_at = created_at + (now() - ("
                        + " select created_at from chat_messages where id = ?)) where conversation_id = ?",
                        c.b.reply, c.b.conversation);
            }
            compare(soft, c, heartbeat);
        }
        soft.assertAll();
    }

    @SuppressWarnings("unchecked")
    private void compare(SoftAssertions soft, Case c, Heartbeat heartbeat) {
        String label = "case " + c.id + " " + c.name;
        FakeAi ai = new FakeAi(c.ai);
        jdbc.update("delete from task_queue");
        jdbc.update("insert into task_queue (id, type, payload, attempts) values (gen_random_uuid(), ?, ?::jsonb, ?)",
                ChatReplyTask.TYPE, JSON.writeValueAsString(Map.of("messageId", c.b.reply.toString())), c.attempts);
        Lease lease = queue.claim(Set.of(ChatReplyTask.TYPE)).orElseThrow();
        Object javaResult = null;
        RuntimeException javaError = null;
        try {
            new WorkerLoop(queue, ai, new JobRegistry(List.of(new ChatReplyJob(service))), props, heartbeat)
                    .processOne(lease);
            javaResult = JSON.readValue(jdbc.queryForObject("select result::text from task_queue where id = ?",
                    String.class, lease.task().id()), Object.class);
        } catch (RuntimeException e) {
            javaError = e;
        }

        // Python 쪽(사용자 A)의 값 — 녹화에서 읽는다. 갱신(UPDATE)이면 같은 모양을 B 에서 만든다
        Map<String, Object> javaSide = new LinkedHashMap<>();
        javaSide.put("outcome", javaError != null ? Map.of("raised", javaError.getClass().getSimpleName())
                : outcome(c.b, javaResult));
        javaSide.put("request", c.b.mask(ai.call));
        javaSide.put("rows", rows(c.b));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", c.name);
        input.put("ai", c.ai);
        input.put("attempts", c.attempts);
        input.put("expired", c.expired);
        Map<String, Object> py = (Map<String, Object>) JSON.readValue(
                Recordings.answer(label, input, () -> pythonSide(c), () -> javaSide).toString(), Map.class);

        Map<String, Object> outcome = (Map<String, Object>) py.get("outcome");
        boolean pyRaised = outcome.containsKey("raised");
        soft.assertThat(pyRaised).as("%s python outcome %s", label, outcome).isEqualTo(c.raises);
        soft.assertThat(javaError != null).as("%s java raised (%s)", label,
                javaError == null ? null : javaError.getClass().getSimpleName()).isEqualTo(pyRaised);
        if (!pyRaised && javaError == null) {
            JsonNode java = tree(c.b.mask(normalize(javaResult)));
            soft.assertThat((Object) java).as("%s result", label).isEqualTo(tree(outcome.get("result")));
            if (c.expected != null) {
                soft.assertThat(java.toString()).as("%s expected result", label).contains(c.expected);
            }
        }
        soft.assertThat(py.get("request") != null).as("%s python called AI", label).isEqualTo(c.callsAi);
        soft.assertThat(tree(c.b.mask(ai.call))).as("%s request", label).isEqualTo(tree(py.get("request")));
        soft.assertThat(rows(c.b)).as("%s rows", label).isEqualTo(py.get("rows"));
        if (c.check != null) {
            Map<String, Object> request = (Map<String, Object>) py.get("request");
            try {
                c.check.accept(tree(request));
            } catch (AssertionError | RuntimeException e) {
                soft.fail("%s", label + " request: " + e.getMessage());
            }
        }
    }

    /** 녹화할 때 Python 이 돌린 사용자 A 의 값. 사용자마다 다른 id 는 자리 이름으로 바꾼다. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> pythonSide(Case c) {
        Map<String, Object> py = PYTHON.get(c.id);
        Map<String, Object> outcome = (Map<String, Object>) py.get("outcome");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome.containsKey("raised") ? outcome : outcome(c.a, outcome.get("result")));
        out.put("request", c.a.mask(py.get("request")));
        out.put("rows", rows(c.a));
        return out;
    }

    private static Map<String, Object> outcome(Side side, Object result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("result", side.mask(normalize(result)));
        return out;
    }

    /** 예외 클래스 이름은 두 언어가 다르다(의도된 차이) — 접두어만 남긴다. */
    @SuppressWarnings("unchecked")
    private static Object normalize(Object result) {
        if (result instanceof Map<?, ?> map && map.get("reason") instanceof String reason
                && reason.startsWith("AI_ERROR:")) {
            Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) map);
            copy.put("reason", "AI_ERROR");
            return copy;
        }
        return result;
    }

    private static JsonNode tree(Object value) {
        return JSON.readTree(JSON.writeValueAsString(value));
    }

    private List<String> rows(Side side) {
        List<String> rows = new ArrayList<>(jdbc.query("select role::text, status::text, text, safety_status::text"
                        + " from chat_messages where conversation_id = ? order by created_at, id",
                (rs, i) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4),
                side.conversation));
        rows.addAll(jdbc.query("select position, food_name, advice, food_ref_id from chat_food_cards"
                        + " where message_id = ? order by position",
                (rs, i) -> rs.getInt(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4),
                side.reply));
        return rows;
    }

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
        public Map<String, Object> chat(Map<String, Object> request) {
            call = new LinkedHashMap<>(request);
            if (ai.containsKey("error")) {
                throw new AiUnavailableException("boom");
            }
            return AI_JSON.readValue((String) ai.get("response"), Map.class);
        }
    }

    // ─────────────────────────── 사례 ───────────────────────────

    private static final class Side {
        UUID user;
        UUID conversation;
        UUID reply;
        UUID baseMeal;

        /** 사용자마다 다른 id 를 자리 이름으로 바꾼다. */
        Object mask(Object value) {
            if (value == null) {
                return null;
            }
            String json = JSON.writeValueAsString(value)
                    .replace(user.toString(), "<user>")
                    .replace(conversation.toString(), "<conversation>")
                    .replace(reply.toString(), "<reply>");
            if (baseMeal != null) {
                json = json.replace(baseMeal.toString(), "<meal>");
            }
            return JSON.readValue(json, Object.class);
        }
    }

    private static final class Case {
        final int id = CASES.size();
        final String name;
        /** 사용자 · 대화를 넣은 뒤 사례의 데이터를 더한다. */
        final List<Consumer<Seed>> data = new ArrayList<>();
        Map<String, Object> ai = Map.of("response", safe("답", "[]"));
        int attempts;
        boolean expired;
        boolean raises;
        boolean callsAi = true;
        String expected;
        Consumer<JsonNode> check;
        Side a;
        Side b;

        Case(String name) {
            this.name = name;
            CASES.add(this);
        }

        Case with(Consumer<Seed> seed) {
            data.add(seed);
            return this;
        }

        Case answers(String responseJson, String expectedInResult) {
            ai = Map.of("response", responseJson);
            expected = expectedInResult;
            return this;
        }

        Case raises(String responseJson) {
            ai = Map.of("response", responseJson);
            raises = true;
            return this;
        }

        Case noAi(String expectedInResult) {
            callsAi = false;
            expected = expectedInResult;
            return this;
        }

        Case request(Consumer<JsonNode> assertion) {
            check = assertion;
            return this;
        }

        Side seed(JdbcTemplate jdbc) {
            Seed seed = new Seed(jdbc);
            data.forEach(step -> step.accept(seed));
            if (seed.side.reply == null) {
                seed.question("질문").placeholder();
            }
            return seed.side;
        }
    }

    /** 한 사용자에게 데이터를 넣는다. 메시지의 {@code created_at} 은 넣은 순서(clock_timestamp)다. */
    private static final class Seed {
        final JdbcTemplate jdbc;
        final Side side = new Side();
        private final UUID snapshot = UUID.randomUUID();

        Seed(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
            side.user = UUID.randomUUID();
            side.conversation = UUID.randomUUID();
            jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, ?, 175, 500)",
                    side.user, NICKNAME);
            jdbc.update("insert into medication_snapshots (id, user_id, stage) values (?, ?, 'MAINTENANCE')",
                    snapshot, side.user);
            jdbc.update("insert into chat_conversations (id, user_id) values (?, ?)", side.conversation, side.user);
        }

        Seed message(String role, String status, String text, String safety) {
            jdbc.update("insert into chat_messages (id, conversation_id, role, status, text, safety_status) values"
                            + " (gen_random_uuid(), ?, ?::chat_message_role, ?::chat_message_status, ?,"
                            + " ?::safety_status)", side.conversation, role, status, text, safety);
            return this;
        }

        Seed question(String text) {
            return message("USER", "READY", text, null);
        }

        Seed answer(String text) {
            return message("ASSISTANT", "READY", text, "SAFE");
        }

        Seed placeholder() {
            return placeholder("GENERATING", 0);
        }

        Seed placeholder(String status, int ageSeconds) {
            side.reply = UUID.randomUUID();
            if (ageSeconds > 0) { // 앞선 메시지도 함께 과거로 보내 순서를 지킨다
                jdbc.update("update chat_messages set created_at = created_at - make_interval(secs => ?)"
                        + " where conversation_id = ?", ageSeconds + 1, side.conversation);
            }
            jdbc.update("insert into chat_messages (id, conversation_id, role, status, created_at) values"
                            + " (?, ?, 'ASSISTANT', ?::chat_message_status, clock_timestamp() - make_interval(secs => ?))",
                    side.reply, side.conversation, status, ageSeconds);
            return this;
        }

        Seed medication(String drug, String dose, String stage, boolean ended) {
            jdbc.update("insert into medication_records (id, user_id, drug_name, dose_mg, injection_count, stage,"
                            + " effective_from, effective_to) values (gen_random_uuid(), ?, ?, ?::numeric, 1,"
                            + " ?::medication_stage, current_date - 30, case when ? then current_date - 1 end)",
                    side.user, drug, dose, stage, ended);
            return this;
        }

        /** {@code dayOffset} 일 전 KST {@code hour} 시의 끼니. */
        UUID meal(int dayOffset, int hour, String type, String status, boolean skipped, boolean deleted,
                  String... foods) {
            UUID meal = UUID.randomUUID();
            // 앱이 오늘 끼니를 고르는 시계와 같은 "지금". deleted_at 은 있는지만 본다
            jdbc.update("insert into meals (id, user_id, medication_snapshot_id, meal_type, eaten_at, status,"
                            + " raw_text, skipped, deleted_at) values (?, ?, ?, ?::meal_type,"
                            + " (date_trunc('day', " + Recordings.sqlNow() + " at time zone 'Asia/Seoul')"
                            + " - make_interval(days => ?)"
                            + " + make_interval(hours => ?)) at time zone 'Asia/Seoul', ?::meal_status,"
                            + " 'test meal', ?, case when ? then now() end)",
                    meal, side.user, snapshot, type, dayOffset, hour, status, skipped, deleted);
            List<UUID> ids = new ArrayList<>();
            for (int i = 0; i < foods.length; i++) {
                ids.add(UUID.randomUUID());
            }
            ids.sort(java.util.Comparator.comparing(UUID::toString)); // 넣은 순서 = id 순
            for (int i = 0; i < foods.length; i++) {
                jdbc.update("insert into meal_items (id, meal_id, original_food_name, display_name, source)"
                        + " values (?, ?, ?, ?, 'MODEL')", ids.get(i), meal, "원래" + i, foods[i]);
            }
            return meal;
        }

        Seed evaluation(UUID meal, String quantity, String quality, String satiety) {
            jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score,"
                            + " quality_score, satiety_score) values (gen_random_uuid(), ?, 'MAINTENANCE',"
                            + " ?::numeric, ?::numeric, ?::numeric)", meal, quantity, quality, satiety);
            return this;
        }

        Seed feedback(UUID meal, String safety, String body, String suggestions) {
            jdbc.update("insert into meal_feedbacks (id, meal_id, user_id, body, reasoning, suggestions,"
                            + " safety_status) values (gen_random_uuid(), ?, ?, ?, 'r', ?::jsonb, ?::safety_status)",
                    meal, side.user, body, suggestions, safety);
            return this;
        }

        Seed base(UUID meal) {
            side.baseMeal = meal;
            jdbc.update("update chat_conversations set meal_id = ? where id = ?", meal, side.conversation);
            return this;
        }

        Seed longTerm(String type, String start, String safety, String summary, String recommendation, int daysAgo) {
            jdbc.update("insert into long_term_feedbacks (id, user_id, period_type, period_start, period_end,"
                            + " trend_summary, recommendation, safety_status, updated_at) values (gen_random_uuid(),"
                            + " ?, ?::feedback_period_type, ?::date, ?::date + 6, ?, ?, ?::safety_status,"
                            + " now() - make_interval(days => ?))",
                    side.user, type, start, start, summary, recommendation, safety, daysAgo);
            return this;
        }
    }

    private static String q(String s) {
        return JSON.writeValueAsString(s);
    }

    private static String safe(String text, String cardsJson) {
        return "{\"text\": " + q(text) + ", \"modelVersion\": \"m\", \"safetyStatus\": \"SAFE\", \"foodCards\": "
                + cardsJson + "}";
    }

    private static String card(String name, String advice, String refJson) {
        return "{\"foodName\": " + name + ", \"advice\": " + advice + ", \"candidateFoodRefId\": " + refJson + "}";
    }

    private static final String SUGGESTIONS = "[{\"foodName\":\"두부\",\"advice\":\"평소만큼\",\"candidateFoodRefId\":null},"
            + "{\"foodName\":\"\",\"advice\":\"x\"},{\"foodName\":\" \",\"advice\":\" \"},5]";

    private static void buildCases() {
        new Case("컨텍스트 없음");
        new Case("history 규칙")
                .with(s -> s.question("첫 질문").answer("첫 답")
                        .question("막힌 질문").message("ASSISTANT", "READY", null, "BLOCKED")
                        .question("실패한 질문").message("ASSISTANT", "FAILED", null, null)
                        .message("USER", "READY", "", null)
                        .message("ASSISTANT", "READY", "", "SAFE")
                        .message("ASSISTANT", "READY", "검토", "REVIEW_REQUIRED")
                        .question("앞 질문").question("이번 질문").placeholder())
                .request(r -> assertThat(r.get("history").size()).isEqualTo(4));
        new Case("history 상한")
                .with(s -> {
                    for (int i = 0; i < 12; i++) {
                        s.question("q" + i).answer("a" + i);
                    }
                    s.question("마지막").placeholder();
                })
                .request(r -> assertThat(r.get("history").size()).isEqualTo(20));
        new Case("투약 · 오늘 끼니 · 기준 끼니 · 장기 피드백")
                .with(s -> {
                    s.medication("옛약", "1.000", "INITIAL", true).medication("위고비", "0.250", "TITRATION", false);
                    UUID breakfast = s.meal(0, 8, "BREAKFAST", "EVALUATED", false, false, "밥", "국, 건더기", "계란");
                    s.evaluation(breakfast, "72", "50.50", null);
                    s.meal(0, 12, "LUNCH", "EVALUATED", true, false);
                    s.meal(0, 0, "DINNER", "EVALUATED", false, false, "자정");
                    s.meal(0, 13, "LUNCH", "REVIEW_REQUIRED", false, false, "미확정");
                    s.meal(0, 14, "LUNCH", "EVALUATED", false, true, "삭제");
                    s.meal(1, 23, "DINNER", "EVALUATED", false, false, "어제");
                    s.feedback(breakfast, "SAFE", "본문", SUGGESTIONS).base(breakfast);
                    // 고를 수 있는 행 셋 — 고르는 기준은 updated_at 뿐이다. 넣은 순서 · period_start 로는 정답이 안 나온다
                    s.longTerm("WEEKLY", "2025-12-01", "SAFE", "먼저 넣은 추세", "먼저 넣은 제안", 21)
                            .longTerm("WEEKLY", "2026-01-01", "SAFE", "최근 갱신 추세", "최근 갱신 제안", 7)
                            .longTerm("WEEKLY", "2026-05-01", "SAFE", "늦은 기간 추세", "늦은 기간 제안", 14)
                            .longTerm("MONTHLY", "2026-02-01", "SAFE", "   ", "r", 1)
                            .longTerm("WEEKLY", "2026-03-01", "BLOCKED", "막힘", "r", 0)
                            .longTerm("WEEKLY", "2026-04-01", "SAFE", null, "r", 0);
                })
                .request(r -> {
                    assertThat(r.get("context").get("today").get("meals").size()).isEqualTo(3);
                    assertThat(r.get("context").get("baseMeal").get("suggestions").size()).isEqualTo(2);
                    assertThat(r.get("context").get("longTerm").get("trendSummary").asString()).isEqualTo("최근 갱신 추세");
                    assertThat(r.get("context").get("longTerm").get("recommendation").asString()).isEqualTo("최근 갱신 제안");
                });
        new Case("장기 피드백 제안 없음")
                .with(s -> {
                    s.longTerm("WEEKLY", "2026-01-01", "SAFE", "추세", null, 1);
                    s.question("질문").placeholder();
                })
                .request(r -> assertThat(r.get("context").get("longTerm").get("recommendation").isNull()).isTrue());
        for (String[] hidden : new String[][] {{"BLOCKED", "본문"}, {"REVIEW_REQUIRED", "본문"}, {"SAFE", "  "},
                {"SAFE", null}}) {
            new Case("기준 끼니 추천 숨김 " + hidden[0] + "/" + hidden[1])
                    .with(s -> {
                        UUID meal = s.meal(3, 12, "LUNCH", "EVALUATED", false, false, "밥");
                        s.feedback(meal, hidden[0], hidden[1], SUGGESTIONS).base(meal);
                    })
                    .request(r -> assertThat(r.get("context").get("baseMeal").get("suggestions").size()).isZero());
        }
        new Case("확정 전 · 식사 안 함 기준 끼니")
                .with(s -> {
                    UUID meal = s.meal(3, 12, "LUNCH", "REVIEW_REQUIRED", true, false);
                    s.feedback(meal, "SAFE", "본문", SUGGESTIONS).base(meal);
                })
                .request(r -> assertThat(r.get("context").get("baseMeal").get("suggestions").size()).isZero());
        new Case("삭제된 기준 끼니")
                .with(s -> s.base(s.meal(3, 12, "LUNCH", "EVALUATED", false, true, "밥")))
                .request(r -> assertThat(r.get("context").get("baseMeal").isNull()).isTrue());

        String long255 = "😀".repeat(255);
        new Case("카드 거르기").answers(safe("  답  ", "["
                + card(q("두부"), q("조언"), q(FOOD)) + ","
                + card(q("모름"), q("조언"), q("NOPE")) + ","
                + card(q("숫자 id"), q("조언"), "5") + ","
                + card(q(" "), q("조언"), "null") + ","
                + card(q(" "), q("조언"), "null") + ","
                + card(q("이름"), q("  "), "null") + ","
                + card("5", q("조언"), "null") + ","
                + card(q(long255), q("조언"), "null") + ","
                + card(q(long255 + "a"), q("조언"), "null") + ",null,\"x\"]"), "\"cardCount\":4");
        new Case("foodCards 가 배열이 아님").answers(safe("답", "{\"a\":1}"), "\"cardCount\":0");
        new Case("foodCards 없음")
                .answers("{\"text\":\"답\",\"safetyStatus\":\"SAFE\"}", "\"cardCount\":0");
        new Case("BLOCKED").answers("{\"text\":\"버릴 답\",\"safetyStatus\":\"BLOCKED\",\"foodCards\":["
                + card(q("두부"), q("조언"), "null") + "]}", "\"BLOCKED\"");
        new Case("REVIEW_REQUIRED")
                .answers("{\"text\":null,\"safetyStatus\":\"REVIEW_REQUIRED\"}", "\"BLOCKED\"");
        new Case("모르는 safetyStatus").answers("{\"text\":\"답\",\"safetyStatus\":\"safe\"}", "BAD_RESPONSE");
        new Case("safetyStatus 객체").answers("{\"text\":\"답\",\"safetyStatus\":{}}", "BAD_RESPONSE");
        new Case("safetyStatus 없음").answers("{\"text\":\"답\"}", "BAD_RESPONSE");
        new Case("응답 null").answers("null", "BAD_RESPONSE");
        new Case("text 공백").answers(safe("  \n", "[]"), "EMPTY_TEXT");
        new Case("text 숫자").answers("{\"text\":5,\"safetyStatus\":\"SAFE\"}", "EMPTY_TEXT");
        new Case("text 없음").answers("{\"safetyStatus\":\"SAFE\"}", "EMPTY_TEXT");
        Case aiFails = new Case("AI 실패");
        aiFails.ai = Map.of("error", true);
        aiFails.expected = "AI_ERROR";

        new Case("text 에 NUL").raises("{\"text\":\"a\\u0000b\",\"safetyStatus\":\"SAFE\"}");
        new Case("text 에 짝 없는 서로게이트").raises("{\"text\":\"a\\ud800b\",\"safetyStatus\":\"SAFE\"}");
        new Case("카드 조언에 짝 없는 서로게이트")
                .raises(safe("답", "[" + card(q("두부"), "\"a\\udc00\"", "null") + "]"));
        new Case("카드 id 에 짝 없는 서로게이트")
                .raises(safe("답", "[" + card(q("두부"), q("조언"), "\"a\\udc00\"") + "]"));

        new Case("이미 끝난 답").with(s -> s.question("q").placeholder("FAILED", 0)).noAi("NOT_GENERATING");
        Case expired = new Case("만료").with(s -> s.question("q").placeholder("GENERATING", 121)).noAi("EXPIRED");
        expired.expired = true;
        new Case("재시도").noAi("RETRIED").attempts = 1;
        new Case("질문 없음").with(s -> s.answer("a").placeholder()).noAi("NO_QUESTION");
        new Case("빈 질문").with(s -> s.question("q").question("").placeholder()).noAi("NO_QUESTION");
    }
}
