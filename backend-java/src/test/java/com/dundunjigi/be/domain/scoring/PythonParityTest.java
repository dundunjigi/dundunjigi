package com.dundunjigi.be.domain.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.NutrientState;
import com.dundunjigi.be.domain.ScoreAxis;
import com.dundunjigi.be.support.PythonBackendImage;
import com.dundunjigi.be.support.recording.RecordingExtension;
import com.dundunjigi.be.support.recording.Recordings;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Java 채점기가 Python 정본({@code backend/app/services/evaluation/})과 <b>같은 입력에 같은 값</b>을 내는지 본다.
 *
 * <p>Python 의 출력은 녹화한 것을 읽는다 ({@link Recordings#pythonOnly}). 녹화는 Python 코드를 복사하지 않고 테스트
 * 이미지({@link PythonBackendImage})에서 실제 모듈을 import 해 돌려 만든다
 * ({@code src/test/resources/scoring/python_scores.py}).
 *
 * <p>점수 · 상태 · 강조축은 그대로, 비율 · 목표치는 값(compareTo)으로 비교한다. 비율 · 목표치는 반올림 전
 * 28자리 값까지 같아야 한다 — 그래야 점수의 반올림 경계에서도 같다.
 */
@ExtendWith(RecordingExtension.class)
class PythonParityTest {

    private static final long SEED = 20261130L;
    private static final int RANDOM_CASES = 3000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<Map<String, Object>> CASES = new ArrayList<>();
    private static final Map<Integer, Map<String, Object>> PYTHON = new HashMap<>();

    @BeforeAll
    static void runPython() {
        buildCases();
        String payload = JSON.writeValueAsString(CASES);
        JsonNode rows = Recordings.pythonOnly("python", Map.of("sha256",
                        Recordings.sha256(payload.getBytes(StandardCharsets.UTF_8))),
                () -> scoreWithPython(payload));
        for (JsonNode node : rows) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = JSON.treeToValue(node, Map.class);
            PYTHON.put(((Number) row.get("id")).intValue(), row);
        }
    }

    /** 컨테이너에서 {@code python_scores.py} 를 돌려 {@code PARITY} 줄들을 받는다. */
    private static List<Map<?, ?>> scoreWithPython(String payload) {
        List<Map<?, ?>> rows = new ArrayList<>();
        try (GenericContainer<?> python = new GenericContainer<>(PythonBackendImage.get())
                .withCopyToContainer(Transferable.of(payload), "/work/cases.json")
                .withCopyToContainer(MountableFile.forClasspathResource("scoring/python_scores.py"), "/work/python_scores.py")
                // app.services.evaluation 이 import 하는 설정이 요구한다. DB 에는 붙지 않는다.
                .withEnv("DB_URL", "unused:5432/unused")
                .withEnv("DB_USER", "unused")
                .withEnv("DB_PASSWORD", "unused")
                .withEnv("PYTHONPATH", "/srv")
                .withCommand("python", "/work/python_scores.py", "/work/cases.json")
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(5)))) {
            python.start(); // 0 이 아닌 코드로 끝나면 여기서 예외
            for (String line : python.getLogs(OutputFrame.OutputType.STDOUT).split("\n")) {
                if (line.startsWith("PARITY ")) {
                    rows.add(JSON.readValue(line.substring("PARITY ".length()).strip(), Map.class));
                }
            }
        }
        return rows;
    }

    @Test
    void pythonAnsweredEveryCase() {
        assertThat(PYTHON).hasSize(CASES.size());
    }

    @Test
    void javaMatchesPythonOnEveryCase() {
        SoftAssertions soft = new SoftAssertions();
        for (Map<String, Object> c : CASES) {
            int id = (Integer) c.get("id");
            Map<String, Object> py = PYTHON.get(id);
            if (py == null) {
                continue; // pythonAnsweredEveryCase 가 잡는다
            }
            Map<String, Object> java = runJava(c);
            for (Map.Entry<String, Object> e : java.entrySet()) {
                Object expected = py.get(e.getKey());
                Object actual = e.getValue();
                soft.assertThat(same(actual, expected))
                        .as("case %s %s: java=%s python=%s", c, e.getKey(), actual, expected)
                        .isTrue();
            }
        }
        soft.assertAll();
    }

    /** {@code python_scores.py::run} 과 같은 필드를 Java 로 계산한다. */
    private static Map<String, Object> runJava(Map<String, Object> c) {
        MedicationStage stage = MedicationStage.valueOf((String) c.get("stage"));
        StageProfile profile = StageProfiles.profileFor(stage);
        BigDecimal kcal = d(c.get("mealKcal"));
        BigDecimal baseline = d(c.get("baselineMealKcal"));
        BigDecimal protein = d(c.get("proteinG"));
        BigDecimal fiber = d(c.get("fiberG"));
        BigDecimal sodium = d(c.get("sodiumMg"));
        BigDecimal weight = d(c.get("weightKg"));

        Scores scores = RuleEngine.evaluate(profile,
                new MealInput((Integer) c.get("satietyAfterPct"), kcal, baseline, protein, fiber, sodium, weight));
        BigDecimal ratio = RuleEngine.intakeRatioPct(kcal, baseline);
        MealTargets t = RuleEngine.mealTargets(profile.daily(), weight);
        BigDecimal shownProtein = ScoreDisplay.shownTarget(t.proteinG());
        BigDecimal shownFiber = ScoreDisplay.shownTarget(t.fiberG());
        BigDecimal shownSodium = ScoreDisplay.shownTarget(t.sodiumMg());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("quantity", scores.quantity());
        out.put("quality", scores.quality());
        out.put("satiety", scores.satiety());
        out.put("ratio", ratio);
        out.put("roundedRatio", ScoreDisplay.roundedRatio(ratio));
        out.put("targetProteinG", t.proteinG());
        out.put("targetFiberG", t.fiberG());
        out.put("targetSodiumMg", t.sodiumMg());
        out.put("shownProteinG", shownProtein);
        out.put("shownFiberG", shownFiber);
        out.put("shownSodiumMg", shownSodium);
        out.put("stateProtein", name(ScoreDisplay.nutrientState(protein, shownProtein, false)));
        out.put("stateFiber", name(ScoreDisplay.nutrientState(fiber, shownFiber, false)));
        out.put("stateSodium", name(ScoreDisplay.nutrientState(sodium, shownSodium, true)));
        out.put("emphasis", StageProfiles.emphasisFor(stage).stream().map(ScoreAxis::name).toList());
        return out;
    }

    private static boolean same(Object java, Object python) {
        if (java == null || python == null) {
            return java == python;
        }
        if (java instanceof BigDecimal j) {
            return j.compareTo(new BigDecimal((String) python)) == 0;
        }
        if (java instanceof Integer j) {
            return python instanceof Number p && p.intValue() == j && p.doubleValue() == j;
        }
        return Objects.equals(java, python);
    }

    // ── 사례 ────────────────────────────────────────────────

    private static void buildCases() {
        // 1) 단계마다 구간 경계 · 문서 표의 배수. baseline 1000 이면 kcal = ratio × 10 으로 정확하다.
        String[] ratios = {"0", "0.01", "33.3", "40", "50", "56.66", "59.99", "60", "60.01", "65", "70", "84.99", "85",
                "85.01", "90", "100", "102", "105", "105.01", "126", "127.5", "157.5", "170", "180", "210", "255", "315"};
        for (MedicationStage stage : MedicationStage.values()) {
            for (String r : ratios) {
                add(stage, 70, new BigDecimal(r).multiply(BigDecimal.TEN).toPlainString(), "1000", "14", "4", "500", "70");
            }
            // baseline 이 없거나 0 · 음수 → Quantity null
            add(stage, 50, "500", null, "14", "4", "500", "70");
            add(stage, 50, "500", "0", "14", "4", "500", "70");
            add(stage, 50, "500", "-700", "14", "4", "500", "70");
            add(stage, 50, null, "700", "14", "4", "500", "70");
            // 체중 없음 · 0 → Quality null. 단백질 없음 → Quality null
            add(stage, null, "500", "700", "14", "4", "500", null);
            add(stage, null, "500", "700", "14", "4", "500", "0");
            add(stage, null, "500", "700", null, "4", "500", "70");
            // 식이섬유 · 나트륨이 빠지면 남은 가중치로 다시 나눈다
            add(stage, 0, "500", "700", "14", null, "500", "70");
            add(stage, 100, "500", "700", "14", "4", null, "70");
            add(stage, -10, "500", "700", "14", null, null, "70");
            add(stage, 140, "0", "700", "0", "0", "0", "70");
            // HALF_EVEN 경계: 단백질만 · 목표 28g(70kg × 1.2 ÷ 3) 에서 0.645 → 64.5 → 64, 0.655 → 65.5 → 66
            add(stage, 68, "500", "700", "18.06", null, null, "70");
            add(stage, 68, "500", "700", "18.34", null, null, "70");
            add(stage, 68, "500", "700", "14.14", null, null, "70");
            // 나트륨 한도 경계와 배수 (한도 766.66…, 표시 766.7)
            for (String na : new String[] {"766.6", "766.66", "766.67", "766.7", "766.71", "1150", "1533.4", "2300"}) {
                add(stage, 68, "500", "700", "28", "8.3", na, "70");
            }
            // 표시 목표와 같은 값 → SHORT 가 아니라 OK (8.3 / 8.3)
            add(stage, 68, "500", "700", "28", "8.3", "500", "70");
            add(stage, 68, "500", "700", "28", "5.6", "500", "70");
            add(stage, 68, "500", "700", "27.95", "5.55", "500", "70");
        }

        // 2) 무작위. 자리수(0~3) · null 비율을 섞는다.
        Random rnd = new Random(SEED);
        MedicationStage[] stages = MedicationStage.values();
        for (int i = 0; i < RANDOM_CASES; i++) {
            add(stages[rnd.nextInt(stages.length)],
                    rnd.nextInt(10) == 0 ? null : rnd.nextInt(121) - 10,
                    maybe(rnd, 0, 2500, 0.05),
                    maybe(rnd, 0, 1500, 0.05),
                    maybe(rnd, 0, 120, 0.05),
                    maybe(rnd, 0, 30, 0.15),
                    maybe(rnd, 0, 4000, 0.15),
                    maybe(rnd, 0, 160, 0.1));
        }
    }

    private static String maybe(Random rnd, int min, int max, double nullRate) {
        if (rnd.nextDouble() < nullRate) {
            return null;
        }
        int scale = rnd.nextInt(4);
        long unscaled = (long) (min * Math.pow(10, scale)) + (long) (rnd.nextDouble() * (max - min) * Math.pow(10, scale));
        return BigDecimal.valueOf(unscaled, scale).toPlainString();
    }

    private static void add(MedicationStage stage, Integer satiety, String kcal, String baseline,
                            String protein, String fiber, String sodium, String weight) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", CASES.size());
        c.put("stage", stage.name());
        c.put("satietyAfterPct", satiety);
        c.put("mealKcal", kcal);
        c.put("baselineMealKcal", baseline);
        c.put("proteinG", protein);
        c.put("fiberG", fiber);
        c.put("sodiumMg", sodium);
        c.put("weightKg", weight);
        CASES.add(c);
    }

    private static BigDecimal d(Object v) {
        return v == null ? null : new BigDecimal((String) v);
    }

    private static String name(NutrientState s) {
        return s == null ? null : s.name();
    }
}
