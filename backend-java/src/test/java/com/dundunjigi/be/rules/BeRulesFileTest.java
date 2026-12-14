package com.dundunjigi.be.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealEditing;
import com.dundunjigi.be.domain.medication.DrugName;
import com.dundunjigi.be.domain.medication.MedicationRules;
import com.dundunjigi.be.domain.scoring.RuleEngine;
import com.dundunjigi.be.domain.scoring.StageProfiles;
import com.dundunjigi.be.service.chat.ChatReplyWorkerService;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code contract/be-rules.json} 이 Java 코드와 같은지 본다. 같은 파일을 AI 테스트가 AI 사본과 비교한다 —
 * 여기서 실패하면 파일을 고치고, 그러면 AI 테스트가 AI 사본을 맞추라고 알려 준다.
 */
class BeRulesFileTest {

    private static JsonNode rules;

    @BeforeAll
    static void read() throws IOException {
        rules = JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("contract/be-rules.json"), StandardCharsets.UTF_8));
    }

    @Test
    void everyKeyIsCheckedHere() {
        assertThat(rules.propertyNames()).containsExactlyInAnyOrder("stageRuleVersion", "mealsPerDay",
                "sodiumMgPerDay", "stages", "gramUnits", "millilitreUnits", "chatFoodNameMax",
                "syntheticMedication");
    }

    @Test
    void ruleVersionAndMealsPerDay() {
        assertThat(rules.get("stageRuleVersion").asString()).isEqualTo(StageProfiles.STAGE_RULE_VERSION);
        assertThat(rules.get("mealsPerDay").isInt()).isTrue();
        assertThat(rules.get("mealsPerDay").asInt()).isEqualTo(RuleEngine.MEALS_PER_DAY);
    }

    @Test
    void stageTargets() {
        assertThat(decimal(rules.get("sodiumMgPerDay"))).isEqualByComparingTo(StageProfiles.SODIUM_MG_PER_DAY);
        assertThat(rules.get("stages").propertyNames()).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(MedicationStage.values()).map(Enum::name).toList());
        for (MedicationStage stage : MedicationStage.values()) {
            JsonNode node = rules.get("stages").get(stage.name());
            assertThat(node.propertyNames()).containsExactlyInAnyOrder("fiberG", "sodiumMg");
            assertThat(decimal(node.get("fiberG"))).as(stage.name())
                    .isEqualByComparingTo(StageProfiles.profileFor(stage).daily().fiberG());
            assertThat(decimal(node.get("sodiumMg"))).as(stage.name())
                    .isEqualByComparingTo(StageProfiles.profileFor(stage).daily().sodiumMg());
        }
    }

    @Test
    void units() {
        assertThat(texts(rules.get("gramUnits"))).containsExactlyInAnyOrderElementsOf(MealEditing.GRAM_UNITS);
        assertThat(texts(rules.get("millilitreUnits")))
                .containsExactlyInAnyOrderElementsOf(MealEditing.MILLILITRE_UNITS);
    }

    @Test
    void chatFoodNameMax() {
        assertThat(rules.get("chatFoodNameMax").isInt()).isTrue();
        assertThat(rules.get("chatFoodNameMax").asInt()).isEqualTo(ChatReplyWorkerService.FOOD_NAME_MAX);
    }

    @Test
    void syntheticMedicationIsAcceptedAndJudged() {
        JsonNode medication = rules.get("syntheticMedication");
        assertThat(medication.propertyNames()).containsExactlyInAnyOrder("drugName", "doseMg", "expectedStage");
        DrugName drug = DrugName.fromValue(medication.get("drugName").asString()).orElseThrow();
        assertThat(DrugName.fromValue(drug.name())).as("enum 상수 이름은 API 값이 아니다").isEmpty();
        assertThat(MedicationRules.judgeStage(drug, decimal(medication.get("doseMg")), null, 1).name())
                .isEqualTo(medication.get("expectedStage").asString());
    }

    /** 소수는 문자열로 적는다 — JSON 숫자를 거치며 근사되지 않게. */
    private static BigDecimal decimal(JsonNode node) {
        assertThat(node.isString()).isTrue();
        return new BigDecimal(node.asString());
    }

    private static List<String> texts(JsonNode array) {
        assertThat(array.isArray()).isTrue();
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asString()));
        return out;
    }
}
