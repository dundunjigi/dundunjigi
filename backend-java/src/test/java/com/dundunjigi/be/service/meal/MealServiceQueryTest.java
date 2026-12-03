package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.time.PyDateTime;
import com.dundunjigi.be.core.time.PythonIsoFormat;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.service.user.ProfileCreateRequest;
import com.dundunjigi.be.service.user.UserService;
import com.dundunjigi.be.support.IntegrationTest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** services.meal.list_meals · get_calendar — 네이티브 SQL 과 조립. */
class MealServiceQueryTest extends IntegrationTest {

    @Autowired MealService service;
    @Autowired UserService users;
    @Autowired JdbcTemplate jdbc;

    UUID user() {
        return users.createProfile(new ProfileCreateRequest(
                "q", new BigDecimal("170"), new BigDecimal("70"), new BigDecimal("600"))).userId();
    }

    static PyDateTime at(String iso) {
        return PythonIsoFormat.parse(iso).orElseThrow();
    }

    UUID photo(UUID user, MealType type, String iso) {
        return service.createPhotoMeal(user, type, at(iso), "meals/" + UUID.randomUUID() + ".jpg", null).mealId();
    }

    UUID skipped(UUID user, MealType type, String iso) {
        return service.createSkipped(user, type, at(iso)).mealId();
    }

    UUID foods(UUID user, MealType type, String iso, String... names) {
        List<SelectedFood> list = new ArrayList<>();
        for (String n : names) {
            list.add(new SelectedFood(null, n, new BigDecimal("100"), "g"));
        }
        return service.createFromFoods(user, type, at(iso), null, list).mealId();
    }

    void evaluate(UUID meal, String quantity, String quality, String satiety) {
        jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                        + " satiety_score) values (?, ?, 'TITRATION'::medication_stage, ?::numeric, ?::numeric, ?::numeric)",
                UUID.randomUUID(), meal, quantity, quality, satiety);
    }

    void stage(UUID meal, MedicationStage stage) {
        jdbc.update("update medication_snapshots set stage = ?::medication_stage where id ="
                + " (select medication_snapshot_id from meals where id = ?)", stage.name(), meal);
    }

    static String b64(String raw) {
        return Base64.getUrlEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    // ---------- list ----------

    @Test
    void pages_newest_first_with_cursor() {
        UUID user = user();
        Set<UUID> all = new HashSet<>();
        for (int i = 0; i < 23; i++) {
            all.add(skipped(user, MealType.SNACK, String.format("2026-09-%02dT08:00:00+09:00", i + 1)));
        }
        // 같은 시각 두 끼니 — id 내림차순으로 끊긴다
        all.add(skipped(user, MealType.LUNCH, "2026-09-10T08:00:00.5+09:00"));
        all.add(skipped(user, MealType.DINNER, "2026-09-10T08:00:00.5+09:00"));

        MealList first = service.list(user, null, 20);
        assertThat(first.items()).hasSize(20);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isNotNull();
        assertThat(first.items().get(0).eatenAt()).isEqualTo("2026-09-23T08:00:00+09:00");

        MealList second = service.list(user, first.nextCursor(), 20);
        assertThat(second.items()).hasSize(5);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextCursor()).isNull();

        List<MealListItem> merged = new ArrayList<>(first.items());
        merged.addAll(second.items());
        assertThat(merged).extracting(MealListItem::mealId).doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(all);
        // DB 순서와 같다 (eaten_at desc, id desc — uuid 는 Postgres 비교)
        List<UUID> dbOrder = jdbc.queryForList("select id from meals where user_id = ? order by eaten_at desc, id desc",
                UUID.class, user);
        assertThat(merged).extracting(MealListItem::mealId).containsExactlyElementsOf(dbOrder);

        // 커서는 Python 처럼 UTC 시각 + id
        MealListItem last = first.items().get(19);
        assertThat(MealCursor.decode(first.nextCursor()).id()).isEqualTo(last.mealId());
        assertThat(MealCursor.decode(first.nextCursor()).eatenAt().isoformat()).endsWith("+00:00");
    }

    @Test
    void exact_page_has_no_more() {
        UUID user = user();
        skipped(user, MealType.SNACK, "2026-09-01T08:00:00+09:00");
        skipped(user, MealType.SNACK, "2026-09-02T08:00:00+09:00");
        MealList page = service.list(user, null, 2);
        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
        assertThat(service.list(user(), null, 20).items()).isEmpty();
    }

    @Test
    void excludes_deleted_and_other_users() {
        UUID user = user();
        UUID kept = skipped(user, MealType.LUNCH, "2026-09-01T12:00:00+09:00");
        UUID deleted = skipped(user, MealType.DINNER, "2026-09-01T19:00:00+09:00");
        jdbc.update("update meals set deleted_at = now() where id = ?", deleted);
        skipped(user(), MealType.LUNCH, "2026-09-01T12:00:00+09:00");

        assertThat(service.list(user, null, 20).items()).extracting(MealListItem::mealId).containsExactly(kept);
    }

    @Test
    void item_fields() {
        UUID user = user();
        UUID photo = photo(user, MealType.LUNCH, "2026-09-23T12:30:00.25+09:00");
        UUID food = foods(user, MealType.DINNER, "2026-09-23T19:00:00+09:00", "김밥", "라면", "계란");
        UUID skip = skipped(user, MealType.BREAKFAST, "2026-09-23T08:00:00+09:00");
        stage(photo, MedicationStage.MAINTENANCE);
        evaluate(photo, "68.5", "69.5", null);

        List<MealListItem> items = service.list(user, null, 20).items();
        assertThat(items).extracting(MealListItem::mealId).containsExactly(food, photo, skip);

        MealListItem f = items.get(0);
        // 이름 순서는 meal_items.id 순서다 (입력 순서가 아니다)
        List<String> byId = jdbc.queryForList("select display_name from meal_items where meal_id = ? order by id",
                String.class, food);
        assertThat(f.displayName()).isEqualTo(String.join(", ", byId));
        assertThat(f.thumbnailUrl()).isNull();
        assertThat(f.scores()).isNull();
        assertThat(f.mealType()).isEqualTo(MealType.DINNER);
        assertThat(f.stage()).isEqualTo(MedicationStage.PRE_DOSE);

        MealListItem p = items.get(1);
        assertThat(p.displayName()).isEmpty(); // 항목 0개
        String key = jdbc.queryForObject("select image_key from meals where id = ?", String.class, photo);
        assertThat(p.thumbnailUrl()).isEqualTo("/media/" + key);
        assertThat(p.eatenAt()).isEqualTo("2026-09-23T12:30:00.250000+09:00");
        assertThat(p.stage()).isEqualTo(MedicationStage.MAINTENANCE);
        assertThat(p.scores()).isEqualTo(new MealScores(68, 70, null)); // round half even
        assertThat(p.skipped()).isFalse();

        MealListItem s = items.get(2);
        assertThat(s.skipped()).isTrue();
        assertThat(s.displayName()).isEmpty();
        assertThat(s.scores()).isNull();
    }

    @Test
    void naive_cursor_is_read_as_utc() {
        UUID user = user();
        UUID before = skipped(user, MealType.LUNCH, "2026-09-23T03:29:59+00:00");
        UUID same = skipped(user, MealType.DINNER, "2026-09-23T03:30:00+00:00");
        skipped(user, MealType.SNACK, "2026-09-23T03:30:01+00:00");
        // naive 시각은 Postgres 세션 TimeZone(UTC)으로 읽힌다 — 03:30Z 이하만 (같은 시각은 id 가 더 작은 것)
        String cursor = b64("2026-09-23T03:30:00|ffffffff-ffff-ffff-ffff-ffffffffffff");
        MealList page = service.list(user, cursor, 20);
        assertThat(page.items()).extracting(MealListItem::mealId).containsExactly(same, before);
        // 같은 시각이면 id 가 작은 것만 — 0000… 은 아무것도 안 남긴다
        String zero = b64("2026-09-23T03:30:00|00000000-0000-0000-0000-000000000000");
        assertThat(service.list(user, zero, 20).items()).extracting(MealListItem::mealId).containsExactly(before);
    }

    @Test
    void bad_cursor_is_400() {
        assertThatThrownBy(() -> service.list(UUID.randomUUID(), "YQ", 20))
                .isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.BAD_REQUEST);
                    assertThat(e.httpStatus()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("잘못된 cursor 입니다.");
                });
    }

    // ---------- calendar ----------

    @Test
    void calendar_groups_by_kst_day() {
        UUID user = user();
        skipped(user, MealType.SNACK, "2026-08-31T23:30:00+09:00"); // 8월
        UUID b = photo(user, MealType.BREAKFAST, "2026-09-01T00:00:00+09:00"); // 9월 첫 순간
        UUID l = photo(user, MealType.LUNCH, "2026-09-01T12:00:00+09:00");
        UUID d = skipped(user, MealType.DINNER, "2026-09-01T19:00:00+09:00");
        UUID late = photo(user, MealType.SNACK, "2026-09-15T23:30:00+09:00"); // UTC 로는 15일 14:30
        UUID lunch15 = photo(user, MealType.LUNCH, "2026-09-15T12:00:00+09:00");
        UUID lunch15b = photo(user, MealType.LUNCH, "2026-09-15T13:00:00+09:00");
        skipped(user, MealType.SNACK, "2026-10-01T00:00:00+09:00"); // 10월
        UUID gone = photo(user, MealType.DINNER, "2026-09-20T19:00:00+09:00");
        jdbc.update("update meals set deleted_at = now() where id = ?", gone);
        photo(user(), MealType.DINNER, "2026-09-20T19:00:00+09:00");

        stage(b, MedicationStage.TITRATION);
        stage(l, MedicationStage.TITRATION);
        stage(d, MedicationStage.MAINTENANCE); // 1일의 마지막 끼니
        stage(late, MedicationStage.REDUCED); // 15일의 마지막 끼니
        stage(lunch15, MedicationStage.INITIAL);

        evaluate(b, "60", "61.5", null);
        evaluate(l, "61", "62.5", null);
        evaluate(late, "70", null, null);
        evaluate(lunch15, "70", "70", null);
        evaluate(lunch15b, null, null, null);

        MealCalendar cal = service.calendar(user, "2026-09");
        assertThat(cal.month()).isEqualTo("2026-09");
        assertThat(cal.days()).containsExactly(
                new CalendarDay("2026-09-01", 3, List.of(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER),
                        List.of(MealType.DINNER), MedicationStage.MAINTENANCE),
                new CalendarDay("2026-09-15", 3, List.of(MealType.LUNCH, MealType.SNACK), List.of(),
                        MedicationStage.REDUCED));
        assertThat(cal.summary().totalMeals()).isEqualTo(6);
        // quantity avg(60,61,70,70) = 65.25 → 65 · quality avg(61.5,62.5,70) = 64.666… → 65 · satiety 없음
        assertThat(cal.summary().avgScores()).isEqualTo(new MealScores(65, 65, null));
    }

    @Test
    void calendar_average_rounds_half_even() {
        UUID user = user();
        UUID a = photo(user, MealType.LUNCH, "2026-09-01T12:00:00+09:00");
        UUID c = photo(user, MealType.DINNER, "2026-09-01T19:00:00+09:00");
        evaluate(a, "60", "61", "1");
        evaluate(c, "61", "62", "2");
        // 60.5 → 60 · 61.5 → 62 · 1.5 → 2
        assertThat(service.calendar(user, "2026-09").summary().avgScores()).isEqualTo(new MealScores(60, 62, 2));
    }

    @Test
    void empty_month_still_has_summary_object() {
        MealCalendar cal = service.calendar(user(), "2026-09");
        assertThat(cal.days()).isEmpty();
        assertThat(cal.summary()).isEqualTo(new CalendarSummary(0, new MealScores(null, null, null)));
    }

    @Test
    void december_runs_to_next_january() {
        UUID user = user();
        photo(user, MealType.SNACK, "2026-12-31T23:59:59.999999+09:00");
        photo(user, MealType.SNACK, "2027-01-01T00:00:00+09:00");
        MealCalendar cal = service.calendar(user, "2026-12");
        assertThat(cal.days()).extracting(CalendarDay::date).containsExactly("2026-12-31");
        assertThat(cal.summary().totalMeals()).isEqualTo(1);
        assertThat(service.calendar(user, "2027-01").days()).extracting(CalendarDay::date)
                .containsExactly("2027-01-01");
    }

    @Test
    void year_is_read_with_python_int() {
        UUID user = user();
        photo(user, MealType.SNACK, "2026-09-02T08:00:00+09:00");
        // 정규식 \d 는 유니코드 숫자를 받고 int() 도 받는다. month 는 받은 그대로 돌려준다
        MealCalendar cal = service.calendar(user, "٢٠٢٦-09");
        assertThat(cal.month()).isEqualTo("٢٠٢٦-09");
        assertThat(cal.days()).extracting(CalendarDay::date).containsExactly("2026-09-02");
    }

    @Test
    void year_out_of_range_is_400_with_python_message() {
        assertThatThrownBy(() -> service.calendar(UUID.randomUUID(), "0000-05"))
                .isInstanceOfSatisfying(ApiError.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.BAD_REQUEST);
                    assertThat(e.httpStatus()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("year 0 is out of range");
                });
        assertThatThrownBy(() -> service.calendar(UUID.randomUUID(), "9999-12"))
                .isInstanceOfSatisfying(ApiError.class,
                        e -> assertThat(e.getMessage()).isEqualTo("year 10000 is out of range"));
        // 9999-11 · 0001-01 은 된다
        assertThat(service.calendar(UUID.randomUUID(), "9999-11").days()).isEmpty();
        assertThat(service.calendar(UUID.randomUUID(), "0001-01").days()).isEmpty();
    }
}
