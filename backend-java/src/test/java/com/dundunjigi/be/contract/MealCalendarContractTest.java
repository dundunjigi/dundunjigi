package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class MealCalendarContractTest extends MealContractBase {
    private static final String CALENDAR = MEALS + "/calendar";

    private Exchange month(Vars v, String month) {
        return get(v, CALENDAR + "?month=" + URLEncoder.encode(month, StandardCharsets.UTF_8));
    }

    @Test
    void validatesMonthSyntaxAndPythonYearRange() {
        Vars v = user();
        assertThat(get(v, CALENDAR).java().status()).isEqualTo(422);
        for (String invalid : List.of("2026-1", "2026-13", "2026-01\n")) {
            assertThat(month(v, invalid).java().status()).as(invalid).isEqualTo(422);
        }
        assertThat(month(v, "٢٠٢٦-01").java().status()).isEqualTo(200);
        for (String invalid : List.of("0000-01", "9999-12")) {
            assertThat(month(v, invalid).java().status()).as(invalid).isEqualTo(400);
        }
    }

    @Test
    void decemberUsesKstBoundariesLatestDailyStageSkippedTypesAndRoundedScores() {
        Vars v = user();
        String foods = "[{\"foodRefId\":\"MCT_BANANA\",\"amount\":1,\"unit\":\"g\"}]";
        meal(v, "november", foodsBody("2026-11-30T14:59:59Z", foods, ""));
        meal(v, "midnight", foodsBody("2026-11-30T15:00:00Z", foods, ""));
        meal(v, "skipped", """
                {"eatenAt":"2026-12-01T12:30:00+09:00","mealType":"DINNER","skipped":true}
                """);
        sql(v, "skipped", "update medication_snapshots set stage='TITRATION'"
                + " where id=(select medication_snapshot_id from meals where id=?)");
        meal(v, "last", foodsBody("2026-12-31T14:59:59Z", foods, ""));
        meal(v, "january", foodsBody("2026-12-31T15:00:00Z", foods, ""));
        sql(v, "midnight", "insert into qqs_evaluations (id,meal_id,stage_at_evaluation,quantity_score,quality_score)"
                + " values (gen_random_uuid(),?,'PRE_DOSE',72,73)");
        sql(v, "last", "insert into qqs_evaluations (id,meal_id,stage_at_evaluation,quantity_score,quality_score)"
                + " values (gen_random_uuid(),?,'PRE_DOSE',73,74)");
        Exchange result = month(v, "2026-12");
        assertThat(result.java().status()).isEqualTo(200);
        var data = result.java().body().at("/data");
        assertThat(data.at("/days").size()).isEqualTo(2);
        assertThat(data.at("/days/0/date").asString()).isEqualTo("2026-12-01");
        assertThat(data.at("/days/0/count").asInt()).isEqualTo(2);
        assertThat(data.at("/days/0/stage").asString()).isEqualTo("TITRATION");
        assertThat(data.at("/days/0/skippedMealTypes/0").asString()).isEqualTo("DINNER");
        assertThat(data.at("/days/1/date").asString()).isEqualTo("2026-12-31");
        assertThat(data.at("/summary/totalMeals").asInt()).isEqualTo(3);
        assertThat(data.at("/summary/avgScores/quantity").asInt()).isEqualTo(72);
        assertThat(data.at("/summary/avgScores/quality").asInt()).isEqualTo(74);
        sameRows(v);
    }
}
