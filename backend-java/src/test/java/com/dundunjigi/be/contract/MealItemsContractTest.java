package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MealItemsContractTest extends MealContractBase {
    private static final String ITEMS = MEALS + "/{meal}/items";
    private static final String ITEM = ITEMS + "/{meal_i0}";
    private static final String NUTRITION = ITEM + "/nutrition";
    private static final String FOOD = "{\"foodRefId\":\"MCT_BANANA\"}";
    private static final String ADD = "{\"displayName\":\"계약바나나\",\"amount\":50,\"unit\":\"g\"}";

    private String edit(String id, String name, String amount, String unit) {
        return """
                {"itemId":"%s","displayName":"%s","amount":%s,"unit":"%s"}
                """.formatted(id, name, amount, unit).trim();
    }

    private String updates(String... entries) {
        return "{\"items\":[" + String.join(",", entries) + "]}";
    }

    private Exchange write(Vars v, String method, String path, String body, int status) {
        Exchange result = both(method, path, json("user"), body, v);
        assertThat(result.java().status()).as("%s %s", method, path).isEqualTo(status);
        sameRows(v);
        return result;
    }

    private void rejected(Vars v, String mealId, String itemId, Map<String, String> headers, int status) {
        String items = MEALS + "/" + mealId + "/items";
        String item = items + "/" + itemId;
        String update = updates(edit("{meal_i0}", "계약바나나", "50", "g"));
        var before = rows(v.java.get("user"));
        for (Exchange result : List.of(
                both("POST", items, headers, ADD, v),
                both("PATCH", items, headers, update, v),
                both("DELETE", item, headers, null, v),
                both("PUT", item + "/nutrition", headers, FOOD, v))) {
            assertThat(result.java().status()).isEqualTo(status);
        }
        sameRows(v);
        assertThat(rows(v.java.get("user"))).isEqualTo(before);
    }

    @Test
    void rejectsInvalidIdsAndHidesMissingForeignAndDeletedMeals() {
        Vars v = meal(user(), "meal");
        rejected(v, "bad", "{meal_i0}", json("user"), 422);
        rejected(v, "bad", "{meal_i0}", Map.of("Content-Type", "application/json"), 401);
        for (Map<String, String> headers : List.of(json("user"), Map.of("Content-Type", "application/json"))) {
            int status = headers.containsKey("X-User-Id") ? 422 : 401;
            String badItem = ITEMS + "/broken";
            assertThat(both("DELETE", badItem, headers, null, v).java().status()).isEqualTo(status);
            assertThat(both("PUT", badItem + "/nutrition", headers, FOOD, v).java().status()).isEqualTo(status);
        }
        rejected(v, GHOST, "{meal_i0}", json("user"), 404);
        Vars other = user();
        v.put("other", other.python.get("user"), other.java.get("user"));
        rejected(v, "{meal}", "{meal_i0}", json("other"), 404);
        sql(v, "meal", "update meals set deleted_at=now() where id=?");
        rejected(v, "{meal}", "{meal_i0}", json("user"), 404);
    }

    @Test
    void allFourWritesRejectInitialAnalysisFailedAndSkippedMeals() {
        Vars v = meal(user(), "meal");
        for (String state : List.of("status='ANALYZING',is_recalculation=false", "status='FAILED'",
                "status='EVALUATED',skipped=true")) {
            sql(v, "meal", "update meals set " + state + " where id=?");
            rejected(v, "{meal}", "{meal_i0}", json("user"), 409);
        }
    }

    @Test
    void addItemScalesNutritionOrStoresTheUnmatchedInput() {
        Vars v = meal(user(), "meal");
        assertThat(write(v, "POST", ITEMS, ADD, 201).java().body().at("/data/matched").asBoolean()).isTrue();
        for (String body : List.of(ADD.replace("계약바나나", "zzzzzz"), ADD.replace("\"g\"", "\"개\""),
                ADD.replace("계약바나나", "계약무게없는떡"))) {
            assertThat(write(v, "POST", ITEMS, body, 201).java().body().at("/data/matched").asBoolean()).isFalse();
        }
    }

    @Test
    void patchesModelItemWithAndWithoutAnExistingLinkAndRecordsCorrections() {
        for (boolean linked : List.of(false, true)) {
            for (boolean rename : List.of(false, true)) {
                Vars v = meal(user(), "meal");
                sql(v, "meal", """
                        insert into meal_items(id,meal_id,original_food_name,display_name,estimated_amount,
                            estimated_unit,estimated_amount_g,source,confidence,food_ref_id)
                        values(gen_random_uuid(),?,'계약미역국','계약미역국',2,'ml',2,'MODEL',0.850,%s)
                        """.formatted(linked ? "'MCT_SOUP'" : "null"));
                for (var side : List.of(v.python, v.java)) {
                    side.put("model", jdbc.queryForObject("select id::text from meal_items"
                            + " where meal_id=?::uuid and source='MODEL'", String.class, side.get("meal")));
                }
                String name = rename ? "계약바나나" : "계약미역국";
                write(v, "PATCH", ITEMS, updates(edit("{model}", name, "2.005", "g")), 200);
                var after = rows(v.java.get("user"));
                assertThat(after.stream().filter(s -> s.startsWith("correction ")).count()).isEqualTo(1);
                write(v, "PATCH", ITEMS, updates(edit("{model}", name, "2.005", "G")), 200);
                assertThat(rows(v.java.get("user")).stream().filter(s -> s.startsWith("correction ")).count())
                        .isEqualTo(1);
            }
        }
    }

    @Test
    void invalidBatchLeavesEveryItemUntouched() {
        Vars v = meal(user(), "meal");
        String first = edit("{meal_i0}", "계약미역국", "42", "ml");
        var before = rows(v.java.get("user"));
        write(v, "PATCH", ITEMS, updates(first, edit(GHOST, "계약바나나", "1", "g")), 404);
        assertThat(rows(v.java.get("user"))).isEqualTo(before);
        write(v, "PATCH", ITEMS, updates(first, first), 422);
        write(v, "PATCH", ITEMS, updates(Collections.nCopies(51, first).toArray(String[]::new)), 422);
        assertThat(rows(v.java.get("user"))).isEqualTo(before);
        write(v, "PATCH", ITEMS, updates(first, edit("{meal_i1}", "계약계란말이", "2", "개")), 200);
    }

    @Test
    void deletingTheLastItemAllowsAnEmptyMealAndRejectsASecondDelete() {
        Vars v = meal(user(), "meal", foodsBody("[{\"foodRefId\":\"MCT_SOUP\",\"amount\":1,\"unit\":\"g\"}]", ""));
        write(v, "DELETE", ITEM, null, 200);
        assertThat(rows(v.java.get("user"))).noneMatch(s -> s.startsWith("item "));
        write(v, "DELETE", ITEM, null, 404);
    }

    @Test
    void nutritionAcceptsCandidateOrManualInputAndComparesValidationErrors() {
        Vars v = meal(user(), "meal");
        for (String invalid : List.of("{}", "{\"manual\":{}}", "{\"manual\":{\"kcal\":1.0001}}",
                "{\"foodRefId\":\"MCT_BANANA\",\"manual\":{\"kcal\":1}}")) {
            write(v, "PUT", NUTRITION, invalid, 422);
        }
        write(v, "PUT", NUTRITION, "{\"foodRefId\":\"MCT_ABSENT\"}", 404);
        write(v, "PUT", NUTRITION, FOOD, 200);
        Exchange noServing = write(v, "PUT", NUTRITION, "{\"foodRefId\":\"MCT_NOSERV\"}", 200);
        assertThat(noServing.java().body().at("/error/code").asString()).isEqualTo("NUTRITION_NOT_MATCHED");
        write(v, "PUT", NUTRITION, "{\"manual\":{\"kcal\":12.345,\"sodiumMg\":0}}", 200);
    }

    @Test
    void everyEditOfEvaluatedMealClearsTotalsAndEvaluation() {
        for (String method : List.of("POST", "PATCH", "DELETE", "PUT")) {
            Vars v = meal(user(), "meal");
            sql(v, "meal", "update meals set status='EVALUATED',total_kcal=100 where id=?");
            sql(v, "meal", "insert into qqs_evaluations(id,meal_id,stage_at_evaluation,quality_score)"
                    + " values(gen_random_uuid(),?,'PRE_DOSE',82)");
            switch (method) {
                case "POST" -> write(v, method, ITEMS, ADD, 201);
                case "PATCH" -> write(v, method, ITEMS, updates(edit("{meal_i0}", "계약미역국", "25", "g")), 200);
                case "DELETE" -> write(v, method, ITEM, null, 200);
                case "PUT" -> write(v, method, NUTRITION, FOOD, 200);
            }
            assertThat(jdbc.queryForObject("""
                    select total_kcal is null and not exists(select 1 from qqs_evaluations q where q.meal_id=m.id)
                    from meals m where m.id=?::uuid
                    """, Boolean.class, v.java.get("meal"))).isTrue();
        }
    }
}
