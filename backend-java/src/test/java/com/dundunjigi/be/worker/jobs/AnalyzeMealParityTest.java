package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiRequestRejectedException;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.infra.storage.LocalDiskStorage;
import com.dundunjigi.be.infra.storage.StorageTestProps;
import com.dundunjigi.be.service.meal.MealAnalysisService;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.support.PythonBackendImage;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import com.dundunjigi.be.support.recording.ReplayClockConfig;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.WorkerLoop;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Java {@code meal.analyze} 가 Python 정본({@code backend/app/worker/jobs/analyze_meal.py})과 <b>같은 입력에 같은 결과</b>를
 * 내는지 본다 — 작업 결과(raise 여부 · task result) · 식사 상태 · {@code meal_items} 행 · AI 에 보낸 요청.
 *
 * <p>Python 의 답은 녹화한 것을 읽는다 ({@link Recordings#answer}). 녹화할 때({@code -Precordings=python})는 Python 이
 * 사례마다 식사 A 를 만들어 {@code run_inline} 으로 돌린다 ({@code src/test/resources/worker/python_analyze.py}).
 * Java 는 같은 값의 식사 B 를 넣어 큐로 돌린다(claim → {@link WorkerLoop#processOne}).
 * AI 응답은 사례마다 JSON 문자열 하나로 정해 양쪽이 각자 실제 클라이언트처럼 읽는다 (Python float · Java BigDecimal).
 *
 * <p>food_refs 는 Java 가 사례 전부를 먼저 넣고 커밋한다 — 이름 매칭이 양쪽에서 같은 테이블을 본다.
 * 사례의 food_ref id 는 {@value #REF_PREFIX} 로 시작해 끝나면 지운다.
 */
@ExtendWith(RecordingExtension.class)
@Import(ReplayClockConfig.class)
class AnalyzeMealParityTest extends IntegrationTest {

    private static final String REF_PREFIX = "AMP";
    private static final String MEDIA_BASE = "http://api:8000/media";
    private static final String EATEN_AT = "2026-08-22T12:30:00+00:00";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** {@code HttpAiClient} 와 같은 설정 — JSON 실수는 BigDecimal 로 읽는다. */
    private static final JsonMapper AI_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static final List<Map<String, Object>> CASES = new ArrayList<>();
    /** {@code -Precordings=python} 일 때만 채운다. */
    private static final Map<Integer, Map<String, Object>> PYTHON = new HashMap<>();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired MealAnalysisService meals;
    @Autowired NutritionSearchService nutrition;

    private final QueueProperties props = new QueueProperties(0.05, 3, 30, 120, 1, "");

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc) {
        AlembicPostgres.ensureStarted(); // 스키마가 생긴 뒤에 Python 이 붙는다
        CASES.clear();
        PYTHON.clear();
        buildCases();
        insertFoodRefs(jdbc);
        if (Recordings.mode() == Recordings.Mode.PYTHON) {
            runPython();
        }
    }

    /** {@code app.tests.factories.make_food_ref} 의 기본값 그대로. */
    @SuppressWarnings("unchecked")
    private static void insertFoodRefs(JdbcTemplate jdbc) {
        for (Map<String, Object> c : CASES) {
            for (Map<String, Object> ref : (List<Map<String, Object>>) c.get("foodRefs")) {
                jdbc.update("INSERT INTO food_refs (id, name, category, serving_size, calories, protein_g, fat_g,"
                                + " carbohydrate_g, fiber_g, sodium_mg, dataset_version) VALUES (?, ?, ?::food_category,"
                                + " 100.000, 50.000, 3.000, 1.500, 4.000, 0.500, 600.000, 'test')",
                        ref.get("id"), ref.get("name"), ref.get("category"));
            }
        }
    }

    private static void runPython() {
        byte[] payload = JSON.writeValueAsString(CASES).getBytes(StandardCharsets.UTF_8);
        try (GenericContainer<?> python = new GenericContainer<>(PythonBackendImage.get())
                .withNetwork(AlembicPostgres.network())
                .withCopyToContainer(Transferable.of(payload), "/work/cases.json")
                .withCopyToContainer(MountableFile.forClasspathResource("worker/python_analyze.py"),
                        "/work/python_analyze.py")
                .withEnv("DB_URL", "db:5432/" + AlembicPostgres.databaseName())
                .withEnv("DB_USER", AlembicPostgres.username())
                .withEnv("DB_PASSWORD", AlembicPostgres.password())
                .withEnv("STORAGE_TYPE", "local")
                .withEnv("LOCAL_STORAGE_BASE_URL", MEDIA_BASE)
                .withEnv("PYTHONPATH", "/srv")
                .withCommand("python", "/work/python_analyze.py", "/work/cases.json")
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

    @Test
    void pythonAnsweredEveryCase() {
        JsonNode answered = Recordings.answer("python answered", Map.of("cases", CASES.size()), PYTHON::size,
                CASES::size);
        assertThat(answered.asInt()).isEqualTo(CASES.size());
    }

    @Test
    void javaMatchesPythonOnEveryCase(@TempDir Path tmp) {
        AnalyzeMealJob job = new AnalyzeMealJob(meals, nutrition,
                new LocalDiskStorage(StorageTestProps.local(MEDIA_BASE, tmp.resolve("media").toString())), props);
        Heartbeat heartbeat = new Heartbeat(tmp.resolve("worker-heartbeat"));
        SoftAssertions soft = new SoftAssertions();
        for (Map<String, Object> c : CASES) {
            compare(soft, c, job, heartbeat);
        }
        soft.assertAll();
    }

    /** {@link #seed} 가 넣은 food_refs 는 비교가 돌지 않았어도(필터 · 실패) 지운다 — DB 는 클래스끼리 같이 쓴다. */
    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM task_queue");
        jdbc.update("DELETE FROM meal_items WHERE food_ref_id LIKE ?", REF_PREFIX + "%");
        jdbc.update("DELETE FROM food_refs WHERE id LIKE ?", REF_PREFIX + "%");
    }

    // ─────────────────────────── 비교 ───────────────────────────

    @SuppressWarnings("unchecked")
    private void compare(SoftAssertions soft, Map<String, Object> c, AnalyzeMealJob job, Heartbeat heartbeat) {
        String label = "case " + c.get("id") + " " + c.get("name");
        UUID mealB = seedMeal(c);
        FakeAi ai = new FakeAi((Map<String, Object>) c.get("ai"));

        // Java: 식사 B 를 큐로 돌린다
        jdbc.update("DELETE FROM task_queue");
        jdbc.update("INSERT INTO task_queue (id, type, payload, attempts) VALUES (gen_random_uuid(), ?, ?::jsonb, ?)",
                AnalyzeMealJob.TYPE, JSON.writeValueAsString(payload(mealB)), c.get("attempts"));
        Lease lease = queue.claim(Set.of(AnalyzeMealJob.TYPE)).orElseThrow();
        Map<String, Object> javaOutcome = new LinkedHashMap<>();
        try {
            new WorkerLoop(queue, ai, new JobRegistry(List.of(job)), props, heartbeat).processOne(lease);
            String result = jdbc.queryForObject("SELECT result::text FROM task_queue WHERE id = ?", String.class,
                    lease.task().id());
            javaOutcome.put("result", selfId(result == null ? null : JSON.readValue(result, Map.class), mealB));
        } catch (RuntimeException e) {
            javaOutcome.put("raised", true);
        }

        // Python 쪽(식사 A)의 값 — 녹화에서 읽는다. 갱신(UPDATE)이면 같은 모양을 B 에서 만든다
        Map<String, Object> javaSide = new LinkedHashMap<>();
        javaSide.put("outcome", javaOutcome);
        javaSide.put("status", status(mealB));
        javaSide.put("items", items(mealB));
        javaSide.put("request", withoutOwnIds(ai.call));
        JsonNode recorded = Recordings.answer(label, c, () -> pythonSide(c), () -> javaSide);
        if (recorded.isNull()) {
            soft.fail("%s 녹화한 답이 비어 있다", label);
            return;
        }
        Map<String, Object> py = (Map<String, Object>) plain(recorded);

        // outcome
        Map<String, Object> pyOutcome = (Map<String, Object>) py.get("outcome");
        if (pyOutcome.containsKey("raised")) {
            soft.assertThat(javaOutcome).as("%s outcome (python raised %s)", label, pyOutcome.get("raised"))
                    .containsOnlyKeys("raised");
        } else {
            soft.assertThat(javaOutcome).as("%s outcome", label).isEqualTo(Map.of("result", pyOutcome.get("result")));
        }

        // meals.status
        soft.assertThat(status(mealB)).as("%s status", label).isEqualTo(py.get("status"));

        // meal_items
        List<Map<String, Object>> a = recordedItems(recorded.get("items"));
        List<Map<String, Object>> b = items(mealB);
        soft.assertThat(b.size()).as("%s item count", label).isEqualTo(a.size());
        for (int n = 0; n < Math.min(a.size(), b.size()); n++) {
            soft.assertThat(b.get(n).keySet()).as("%s item %d columns", label, n)
                    .containsExactlyInAnyOrderElementsOf(a.get(n).keySet());
            for (Map.Entry<String, Object> e : a.get(n).entrySet()) {
                Object pyValue = e.getValue();
                Object javaValue = b.get(n).get(e.getKey());
                boolean same = e.getKey().equals("raw_ai_result")
                        ? sameJsonb((String) pyValue, (String) javaValue)
                        : sameValue(pyValue, javaValue);
                soft.assertThat(same).as("%s item %d %s: java=%s python=%s", label, n, e.getKey(), javaValue, pyValue)
                        .isTrue();
            }
        }

        // AI 요청 — mealId · eatenAt 은 각자 값이다
        soft.assertThat(withoutOwnIds(ai.call)).as("%s request", label).isEqualTo(py.get("request"));
    }

    /** 녹화할 때 Python 이 돌린 식사 A 의 값. 자기 식사 id 는 지운다. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> pythonSide(Map<String, Object> c) {
        Map<String, Object> py = PYTHON.get((Integer) c.get("id"));
        if (py == null) {
            return null;
        }
        UUID mealA = UUID.fromString((String) py.get("mealA"));
        Map<String, Object> outcome = (Map<String, Object>) py.get("outcome");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("outcome", outcome.containsKey("raised") ? outcome
                : Map.of("result", selfId((Map<String, Object>) outcome.get("result"), mealA)));
        out.put("status", status(mealA));
        out.put("items", items(mealA));
        out.put("request", withoutOwnIds((Map<String, Object>) py.get("request")));
        return out;
    }

    /** 녹화한 값을 Python 출력을 읽던 때와 같은 Java 값으로 — 실수는 Double. */
    private static Object plain(JsonNode node) {
        return JSON.readValue(node.toString(), Object.class);
    }

    /** 녹화한 {@code meal_items} 행. 수는 DB 에서 읽은 것처럼 BigDecimal 이다. */
    private static List<Map<String, Object>> recordedItems(JsonNode rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> column : row.properties()) {
                JsonNode v = column.getValue();
                item.put(column.getKey(), v.isNull() ? null : v.isNumber() ? v.decimalValue() : v.asString());
            }
            out.add(item);
        }
        return out;
    }

    /**
     * {@code python_analyze.py::_make_meal} 과 같은 값의 식사 B (factories 의 make_user · make_meal · make_meal_item).
     * factory 의 {@code raw_ai_result=None} 은 SQLAlchemy 가 SQL NULL 이 아니라 JSON {@code null} 로 넣는다.
     */
    @SuppressWarnings("unchecked")
    private UUID seedMeal(Map<String, Object> c) {
        Map<String, Object> m = (Map<String, Object>) c.get("meal");
        UUID user = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        UUID meal = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, nickname, height_cm, baseline_meal_kcal) VALUES (?, '종호', 174.0, 700.00)",
                user);
        jdbc.update("INSERT INTO medication_snapshots (id, user_id, stage) VALUES (?, ?, 'MAINTENANCE')", snapshot, user);
        // deleted_at 은 있는지만 본다 — 시각은 결과에 닿지 않는다
        jdbc.update("INSERT INTO meals (id, user_id, medication_snapshot_id, meal_type, image_key, raw_text, eaten_at,"
                        + " status, is_recalculation, deleted_at) VALUES (?, ?, ?, 'LUNCH', ?, ?, ?::timestamptz,"
                        + " ?::meal_status, ?, CASE WHEN ? THEN now() END)",
                meal, user, snapshot, m.get("imageKey"), m.get("rawText"), EATEN_AT, m.get("status"),
                m.get("recalculation"), m.get("deleted"));
        for (Map<String, Object> i : (List<Map<String, Object>>) c.get("existingItems")) {
            BigDecimal amount = new BigDecimal((String) i.get("amount"));
            String unit = (String) i.get("unit");
            boolean model = i.get("source").equals("MODEL");
            jdbc.update("INSERT INTO meal_items (id, meal_id, original_food_name, display_name, estimated_amount,"
                            + " estimated_unit, estimated_amount_g, confirmed_amount, confirmed_unit, confirmed_amount_g,"
                            + " confidence, source, raw_ai_result) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                            + " ?::meal_item_source, 'null'::jsonb)",
                    UUID.randomUUID(), meal, i.get("name"), i.get("name"),
                    model ? amount : null, model ? unit : null, model ? grams(amount, unit) : null,
                    model ? null : amount, model ? null : unit, model ? null : grams(amount, unit),
                    model ? new BigDecimal("0.620") : null, i.get("source"));
        }
        return meal;
    }

    /** {@code services/meal.py::to_grams} 중 사례가 쓰는 단위(g · 개)만. 녹화할 때 A 의 행과 비교된다. */
    private static BigDecimal grams(BigDecimal amount, String unit) {
        return unit.equals("g") ? amount : null;
    }

    /** 자기 식사 id 를 {@code <self>} 로 바꾼다. Skip 결과(null)는 {@code <null>} — {@code Map.of} 가 null 을 받지 않는다. */
    private static Object selfId(Map<String, Object> result, UUID own) {
        if (result == null) {
            return "<null>";
        }
        Map<String, Object> copy = new LinkedHashMap<>(result);
        if (own.toString().equals(copy.get("mealId"))) {
            copy.put("mealId", "<self>");
        }
        return copy;
    }

    private static Map<String, Object> withoutOwnIds(Map<String, Object> request) {
        if (request == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>(request);
        copy.remove("mealId");
        copy.remove("eatenAt");
        return copy;
    }

    private static boolean sameValue(Object py, Object java) {
        if (py == null || java == null) {
            return py == java;
        }
        if (py instanceof BigDecimal p && java instanceof BigDecimal j) {
            return p.compareTo(j) == 0;
        }
        return Objects.equals(py, java);
    }

    private boolean sameJsonb(String py, String java) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT (?::jsonb) IS NOT DISTINCT FROM (?::jsonb)",
                Boolean.class, py, java));
    }

    /** {@code services/meal.py::create_meal} 이 넣는 payload 그대로. */
    private Map<String, Object> payload(UUID meal) {
        Map<String, Object> row = jdbc.queryForMap("SELECT meal_type::text AS meal_type, image_key, raw_text"
                + " FROM meals WHERE id = ?", meal);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("mealId", meal.toString());
        p.put("mealType", row.get("meal_type"));
        p.put("eatenAt", EATEN_AT);
        p.put("stage", "MAINTENANCE");
        p.put("imageKey", row.get("image_key"));
        p.put("rawText", row.get("raw_text"));
        return p;
    }

    private String status(UUID meal) {
        return jdbc.queryForObject("SELECT status::text FROM meals WHERE id = ?", String.class, meal);
    }

    private List<Map<String, Object>> items(UUID meal) {
        return jdbc.queryForList("SELECT food_ref_id, original_food_name, display_name, estimated_amount,"
                + " estimated_unit, estimated_amount_g, confirmed_amount, confirmed_unit, confirmed_amount_g, confidence,"
                + " source::text AS source, raw_ai_result::text AS raw_ai_result FROM meal_items WHERE meal_id = ?"
                + " ORDER BY source, original_food_name, display_name", meal);
    }

    /** 사례의 응답 JSON 을 {@code HttpAiClient} 처럼 읽어 돌려주거나 정해진 예외를 던진다. */
    static final class FakeAi implements AiClient {
        private final Map<String, Object> ai;
        Map<String, Object> call;

        FakeAi(Map<String, Object> ai) {
            this.ai = ai;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Map<String, Object> analyzeMeal(Map<String, Object> request) {
            call = new LinkedHashMap<>(request);
            Object error = ai.get("error");
            if ("retryable".equals(error)) {
                throw new AiUnavailableException("boom");
            }
            if ("rejected".equals(error)) {
                throw new AiRequestRejectedException(400, "/analyze-meal");
            }
            return AI_JSON.readValue((String) ai.get("response"), Map.class);
        }
    }

    // ─────────────────────────── 사례 ───────────────────────────

    /** 응답 JSON 조각. 인자는 이미 JSON 으로 쓴 값이다 ({@link #q} 로 문자열을 감싼다). */
    private static String item(String name, String amount, String unit, String confidence, String candidate) {
        return "{\"originalFoodName\": " + name + ", \"estimatedAmount\": " + amount + ", \"unit\": " + unit
                + ", \"confidence\": " + confidence + ", \"candidateFoodRefId\": " + candidate
                + ", \"clarifyQuestion\": null}";
    }

    private static String item(String name, String amount, String unit, String confidence) {
        return item(name, amount, unit, confidence, "null");
    }

    private static String amount(String amount) {
        return item(q("참치김밥"), amount, q("g"), "0.62");
    }

    private static String confidence(String confidence) {
        return item(q("참치김밥"), "250", q("g"), confidence);
    }

    private static String named(String nameJson) {
        return item(nameJson, "250", q("g"), "0.62");
    }

    private static String q(String s) {
        return JSON.writeValueAsString(s);
    }

    private static String responseWith(String safetyStatus, String... items) {
        return "{\"mealId\": \"ignored\", \"modelVersion\": \"stub-vision-0\", \"safetyStatus\": " + q(safetyStatus)
                + ", \"items\": [" + String.join(", ", items) + "]}";
    }

    private static String response(String... items) {
        return responseWith("SAFE", items);
    }

    private static String rawItems(String itemsJson) {
        return "{\"modelVersion\": \"stub-vision-0\", \"safetyStatus\": \"SAFE\", \"items\": " + itemsJson + "}";
    }

    private static final class Case {
        final Map<String, Object> c = new LinkedHashMap<>();
        final Map<String, Object> meal = new LinkedHashMap<>();
        final List<Map<String, Object>> refs = new ArrayList<>();
        final List<Map<String, Object>> existing = new ArrayList<>();

        Case(String name) {
            c.put("id", CASES.size());
            c.put("name", name);
            c.put("foodRefs", refs);
            c.put("meal", meal);
            c.put("existingItems", existing);
            c.put("attempts", 0);
            meal.put("status", "ANALYZING");
            meal.put("deleted", false);
            meal.put("recalculation", false);
            meal.put("imageKey", null);
            meal.put("rawText", "김밥 한 줄");
        }

        String prefix() {
            return REF_PREFIX + c.get("id") + "_";
        }

        Case ref(String suffix, String name) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", prefix() + suffix);
            r.put("name", name);
            r.put("category", "GENERAL");
            refs.add(r);
            return this;
        }

        Case meal(String key, Object value) {
            meal.put(key, value);
            return this;
        }

        Case existing(String source, String name, String unit, String amount) {
            Map<String, Object> i = new LinkedHashMap<>();
            i.put("source", source);
            i.put("name", name);
            i.put("unit", unit);
            i.put("amount", amount);
            existing.add(i);
            return this;
        }

        Case attempts(int attempts) {
            c.put("attempts", attempts);
            return this;
        }

        void respond(String responseJson) {
            Map<String, Object> ai = new LinkedHashMap<>();
            ai.put("response", responseJson);
            c.put("ai", ai);
            CASES.add(c);
        }

        void fail(String error) {
            c.put("ai", Map.of("error", error));
            CASES.add(c);
        }
    }

    private static Case of(String name) {
        return new Case(name);
    }

    private static void buildCases() {
        String basic = item(q("참치김밥"), "250", q("g"), "0.62");

        // 기본
        of("기본 성공").respond(response(basic));
        of("항목 0개").respond(response());
        of("항목 3개 g · 개 · ml").respond(response(basic, item(q("삶은 계란"), "2", q("개"), "0.96"),
                item(q("우유"), "200", q("ml"), "0.8")));

        // 후보 · 이름 매칭 (이름은 사례마다 고유해 다른 사례의 1위를 가로채지 않는다)
        Case real = of("실재 candidate").ref("REF", "파리티실재후보김밥");
        real.respond(response(item(q("아무이름"), "250", q("g"), "0.62", q(real.prefix() + "REF"))));
        Case byName = of("비실재 candidate + 이름 매칭 성공").ref("REF", "파리티된장국오번");
        byName.respond(response(item(q("파리티된장국오번"), "250", q("g"), "0.62", q(byName.prefix() + "NOPE"))));
        Case noMatch = of("비실재 candidate + 이름 매칭 실패");
        noMatch.respond(response(item(q("qzxwv매칭불가"), "250", q("g"), "0.62", q(noMatch.prefix() + "NOPE"))));
        of("candidate null + 이름 매칭").ref("REF", "파리티비빔밥칠번")
                .respond(response(item(q("파리티비빔밥칠번"), "250", q("g"), "0.62")));

        // 기존 항목
        of("기존 MODEL 2 + USER 1").existing("MODEL", "옛 인식 하나", "g", "100.00")
                .existing("MODEL", "옛 인식 둘", "개", "2.00").existing("USER", "사용자 추가", "g", "50.00")
                .respond(response(item(q("새 인식"), "300", q("g"), "0.7")));

        // 건너뛰기
        of("지운 식사").meal("deleted", true).respond(response(basic));
        for (String s : List.of("REVIEW_REQUIRED", "EVALUATED", "FAILED")) {
            of("상태 " + s).meal("status", s).respond(response(basic));
        }
        of("재계산 대기").meal("recalculation", true).existing("MODEL", "사용자가 고친 것", "g", "100.00")
                .respond(response(basic));

        // 요청
        of("이미지 키 있음").meal("imageKey", "meals/u/a b.jpg").meal("rawText", null).respond(response(basic));
        of("이미지 키 빈 문자열").meal("imageKey", "").respond(response(basic));
        of("rawText 만").meal("imageKey", null).meal("rawText", "닭가슴살 샐러드").respond(response(basic));

        // 반올림 경계 (JSON 실수 — Python float · Java BigDecimal)
        for (String a : List.of("0.005", "0.015", "2.675", "999999.994", "999999.995", "1E+999999", "1e-400")) {
            of("amount " + a).respond(response(amount(a)));
        }
        for (String cf : List.of("0.0005", "0.9995", "1.0005", "1.0015")) {
            of("confidence " + cf).respond(response(confidence(cf)));
        }

        // 문자열 경계
        of("이름 앞뒤 공백").respond(response(named(q("  참치김밥 \t"))));
        of("이름 앞뒤 NBSP").respond(response(named(q(" 참치김밥 "))));
        of("이름 255 한글").respond(response(named(q("가".repeat(255)))));
        of("이름 256 한글").respond(response(named(q("가".repeat(256)))));
        of("이름 이모지 255").respond(response(named(q("😀".repeat(255)))));
        of("이름 이모지 256").respond(response(named(q("😀".repeat(256)))));
        of("이름 NUL").respond(response(named(q("김\u0000밥"))));
        of("이름 공백뿐").respond(response(named(q("   "))));
        of("unit 32").respond(response(item(q("참치김밥"), "250", q("x".repeat(32)), "0.62")));
        of("unit 33").respond(response(item(q("참치김밥"), "250", q("x".repeat(33)), "0.62")));
        of("이름 숫자").respond(response(named("123")));
        of("candidate 숫자").respond(response(item(q("참치김밥"), "250", q("g"), "0.62", "123")));
        of("clarifyQuestion NUL 첫 시도").respond(response(
                basic.replace("\"clarifyQuestion\": null", "\"clarifyQuestion\": " + q("속\u0000재료"))));
        of("clarifyQuestion NUL 마지막 시도").attempts(2).respond(response(
                basic.replace("\"clarifyQuestion\": null", "\"clarifyQuestion\": " + q("속\u0000재료"))));

        // raw_ai_result 의 실수 — Python 은 float 로 읽어 저장한다
        for (String cq : List.of("0.1000000000000000000001", "1e-400", "1e999", "12345678901234567890123")) {
            of("clarifyQuestion " + cq).respond(response(
                    basic.replace("\"clarifyQuestion\": null", "\"clarifyQuestion\": " + cq)));
        }
        of("clarifyQuestion 1e999 마지막 시도").attempts(2).respond(response(
                basic.replace("\"clarifyQuestion\": null", "\"clarifyQuestion\": 1e999")));

        // amount 이상값
        for (String a : List.of(q("12"), q(" 3 "), q("1_0"), q("abc"), "true", "null", q("NaN"), q("Infinity"),
                q("1E+999999"), q("1E-2147483649"), q("-1E-2147483649"), q("1E+2147483648"), q("0E+2147483648"),
                q("1E-99999999999999999999"), q("0E+99999999999999999999"), q("-0"), "-1",
                // Python decimal maxcontext 경계: 지수 999999999999999999 · -1999999999999999997
                q("0E+999999999999999999"), q("0E+1000000000000000000"), q("1E+999999999999999999"),
                q("1E-1999999999999999997"), q("1E-1999999999999999998"), q("0E-1999999999999999997"),
                q("0E-1999999999999999998"), q("10E-1999999999999999998"), q("0.1E-1999999999999999996"),
                q("0.1E-1999999999999999997"), q("-0.00E+1000000000000000001"))) {
            of("amount " + a).respond(response(amount(a)));
        }
        of("amount abc 마지막 시도").attempts(2).respond(response(amount(q("abc"))));

        // 응답 메타
        of("safetyStatus BLOCKED").respond(responseWith("BLOCKED", basic));
        of("modelVersion 누락").respond("{\"safetyStatus\": \"SAFE\", \"items\": [" + basic + "]}");
        of("safetyStatus 누락").respond("{\"modelVersion\": \"m\", \"items\": [" + basic + "]}");

        // AI 실패
        of("retryable 첫 시도").fail("retryable");
        of("retryable 마지막 시도").attempts(2).fail("retryable");
        of("rejected 첫 시도").fail("rejected");

        // items 가 리스트가 아님
        for (String items : List.of("\"abc\"", "{}", "\"\"", "5", "null", "{\"a\": 1}")) {
            of("items " + items).respond(rawItems(items));
        }
        of("items 문자열 마지막 시도").attempts(2).respond(rawItems("\"abc\""));
        of("항목이 객체가 아님").respond(rawItems("[1]"));
    }
}
