package com.dundunjigi.be.service.nutrition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.domain.food.NutritionInfo;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class NutritionSearchServiceTest extends IntegrationTest {

    private static final String DATASET = "nss-test";

    @Autowired NutritionSearchService service;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        cleanUp(jdbc);
        row("nss-b", "쌍화탕테스트", "100.000", "155.500");
        row("nss-a", "쌍화차테스트", "30.000", "NaN");
    }

    @AfterAll
    static void cleanUp(@Autowired JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM food_refs WHERE dataset_version = ?", DATASET);
    }

    private void row(String id, String name, String serving, String kcal) {
        jdbc.update("INSERT INTO food_refs (id, name, category, serving_size, calories, protein_g, dataset_version)"
                + " VALUES (?, ?, 'GENERAL', ?::numeric, ?::numeric, 1.000, ?)", id, name, serving, kcal, DATASET);
    }

    @Test
    void resolveByFoodRefIdScales() {
        NutritionInfo n = service.resolveByFoodRefId("nss-b", new BigDecimal("120"));
        assertThat(n.kcal()).isEqualTo(186.60);
        assertThat(service.resolveByFoodRefId("nss-a", new BigDecimal("100")).kcal()).isNull();
        assertThat(service.resolveByFoodRefId("nss-a", null)).isNull();
    }

    @Test
    void resolveByFoodRefIdMissing() {
        assertThatThrownBy(() -> service.resolveByFoodRefId("nss-none", BigDecimal.ONE))
                .isInstanceOf(FoodRefNotFoundException.class)
                .hasMessage("food_ref nss-none 를 찾을 수 없습니다.");
    }

    @Test
    void foodNames() {
        assertThat(service.foodNames(List.of("nss-a", "nss-b")))
                .isEqualTo(Map.of("nss-a", "쌍화차테스트", "nss-b", "쌍화탕테스트"));
        assertThatThrownBy(() -> service.foodNames(List.of("nss-z", "nss-a", "nss-y")))
                .isInstanceOf(FoodRefNotFoundException.class)
                .hasMessage("food_ref nss-y, nss-z 를 찾을 수 없습니다.");
    }

    @Test
    void resolveMatch() {
        NutritionMatch m = service.resolveMatch("쌍화탕테스트", new BigDecimal("50")).orElseThrow();
        assertThat(m.foodRefId()).isEqualTo("nss-b");
        assertThat(m.nutrition().kcal()).isEqualTo(77.75);
        assertThat(service.resolveMatch("_", BigDecimal.ONE)).isEmpty();
        assertThat(service.resolveMatch("   ", BigDecimal.ONE)).isEmpty();
    }
}
