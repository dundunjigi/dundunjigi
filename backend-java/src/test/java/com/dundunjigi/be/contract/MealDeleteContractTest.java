package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MealDeleteContractTest extends MealContractBase {
    private static final String PATH = MEALS + "/{meal}";

    @Test
    void deletesOwnedMealAndExcludesItFromList() {
        Vars vars = meal(user(), "meal");

        Exchange deleted = both("DELETE", PATH, as("user"), (byte[]) null, vars, Set.of("/data/deletedAt"));
        assertThat(deleted.java().status()).isEqualTo(200);
        // 쪽마다 같은 단언 — Python 쪽에 저장된 deleted_at 은 녹화한 값
        List<String> stored = eachSide("stored deleted_at", vars, side -> storedDeletedAt(side.get("meal")), String.class);
        assertDeletion(deleted.python(), vars.python.get("meal"), stored.get(0));
        assertDeletion(deleted.java(), vars.java.get("meal"), stored.get(1));
        assertThat(get(vars, MEALS).java().body().at("/data/items").size()).isZero();
        assertThat(both("DELETE", PATH, as("user"), null, vars).java().status()).isEqualTo(404);
        sameRows(vars);
    }

    @Test
    void rejectsInvalidIdAndHidesMissingAndForeignMeals() {
        Vars vars = user();
        Vars other = meal(user(), "meal", foodsBody(
                "[{\"foodRefId\":\"MCT_BANANA\",\"amount\":100,\"unit\":\"g\"}]", ""));
        vars.put("meal", other.python.get("meal"), other.java.get("meal"));
        assertThat(both("DELETE", PATH, as("user"), null, vars).java().status()).isEqualTo(404);
        assertThat(both("DELETE", PATH, as("user"), null, vars.put("meal", GHOST, GHOST)).java().status())
                .isEqualTo(404);
        assertThat(both("DELETE", MEALS + "/invalid", as("user"), null, vars).java().status()).isEqualTo(422);
        assertThat(both("DELETE", MEALS + "/invalid", Map.of(), null, vars).java().status()).isEqualTo(401);
        assertThat(get(other, MEALS).java().body().at("/data/items").size()).isEqualTo(1);
    }

    /** 저장된 deleted_at (없으면 null). */
    private String storedDeletedAt(String mealId) {
        Timestamp stored = jdbc.queryForObject("select deleted_at from meals where id = ?::uuid",
                Timestamp.class, mealId);
        return stored == null ? null : stored.toInstant().toString();
    }

    private void assertDeletion(Exchange.Response response, String mealId, String stored) {
        assertThat(response.body().at("/data/mealId").asText()).isEqualTo(mealId);
        OffsetDateTime deletedAt = OffsetDateTime.parse(response.body().at("/data/deletedAt").asText());
        assertThat(deletedAt.getOffset().getId()).isEqualTo("+09:00");
        assertThat(stored).isNotNull();
        assertThat(deletedAt.toInstant()).isEqualTo(Instant.parse(stored));
        assertThat(response.body().at("/data/affectedInsights").isArray()).isTrue();
        assertThat(response.body().at("/data/affectedInsights").size()).isZero();
    }
}
