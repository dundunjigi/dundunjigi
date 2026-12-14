package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MealDetailContractTest extends MealContractBase {
    @Test
    void showsReviewMealWithItemNutritionAndNoEvaluation() {
        Vars vars = meal(user(), "meal", foodsBody(
                "[{\"foodRefId\":\"MCT_EGGROLL\",\"amount\":120,\"unit\":\"g\"}]", ""));
        Exchange result = get(vars, MEALS + "/{meal}");
        assertThat(result.java().status()).isEqualTo(200);
        assertThat(result.java().body().at("/data/status").asText()).isEqualTo("REVIEW_REQUIRED");
        assertThat(result.java().body().at("/data/items/0/nutritionSource").asText()).isEqualTo("PUBLIC_DB");
        assertThat(result.java().body().at("/data/scores").isNull()).isTrue();
    }

    @Test
    void showsSkippedMealWithNullScoresAndHidesDeletedMeal() {
        Vars vars = user();
        both("POST", MEALS, json("user"),
                "{\"mealType\":\"LUNCH\",\"eatenAt\":\"" + EATEN_AT + "\",\"skipped\":true}", vars)
                .capture(vars, "meal", "/data/mealId");
        Exchange result = get(vars, MEALS + "/{meal}");
        assertThat(result.java().status()).isEqualTo(200);
        assertThat(result.java().body().at("/data/scores/quantity").isNull()).isTrue();
        assertThat(result.java().body().at("/data/steps").size()).isZero();
        sql(vars, "meal", "update meals set deleted_at = now() where id = ?");
        assertThat(get(vars, MEALS + "/{meal}").java().status()).isEqualTo(404);
    }
}
