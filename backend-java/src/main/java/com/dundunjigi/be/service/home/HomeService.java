package com.dundunjigi.be.service.home;

import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.repository.HomeQueries;
import com.dundunjigi.be.repository.MealListQueries;
import com.dundunjigi.be.repository.UserRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 홈 화면 조립. 정본 backend/app/services/home.py. 투약 카드는 컨트롤러가 구해 넘긴다. 읽기 전용. */
@Service
public class HomeService {

    /** missingMealTypes 에 들어갈 수 있는 끼니와 그 순서. SNACK 은 "빠진 끼니" 가 아니다. */
    private static final List<MealType> MAIN_MEALS = List.of(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER);

    private final UserRepository users;
    private final HomeQueries queries;
    private final MealListQueries meals;
    private final FileStorage storage;

    public HomeService(UserRepository users, HomeQueries queries, MealListQueries meals, FileStorage storage) {
        this.users = users;
        this.queries = queries;
        this.meals = meals;
        this.storage = storage;
    }

    /** @param now "오늘" 과 "몇 분 전" 의 기준이 되는 한 순간 */
    @Transactional(readOnly = true)
    public HomeView home(UUID userId, HomeView.Medication medication, OffsetDateTime now) {
        if (!users.existsById(userId)) {
            throw new ApiError(ErrorCode.USER_NOT_FOUND, "사용자를 찾을 수 없습니다.", 404);
        }
        LocalDate today = LocalDate.ofInstant(now.toInstant(), PythonTime.KST);
        return new HomeView(today, medication, stomach(userId, now), today(userId, today));
    }

    private HomeView.Stomach stomach(UUID userId, OffsetDateTime now) {
        return queries.latestMealWithSatietyAfter(userId)
                .map(source -> new HomeView.Stomach(
                        queries.latestCheckinPct(source.mealId()).orElse(source.satietyAfter()),
                        source.mealId(),
                        PythonTime.kstIso(source.eatenAt()),
                        minutesSince(source.eatenAt(), now),
                        queries.safeFeedbackBody(source.mealId()).orElse(null)))
                .orElse(null);
    }

    private HomeView.Today today(UUID userId, LocalDate day) {
        List<HomeQueries.MealRow> rows = queries.mealsInRange(userId, kstMidnight(day), kstMidnight(day.plusDays(1)));
        Map<UUID, String> names = meals.displayNames(rows.stream().map(HomeQueries.MealRow::id).toList());
        List<HomeView.Meal> items = rows.stream()
                .map(r -> new HomeView.Meal(r.id(), r.mealType(), PythonTime.kstIso(r.eatenAt()),
                        names.getOrDefault(r.id(), ""),
                        r.imageKey() == null ? null : storage.clientUrl(r.imageKey()),
                        MealScores.ofEvaluation(r.quantity(), r.quality(), r.satiety()),
                        r.skipped()))
                .toList();
        Set<MealType> recorded = rows.stream().map(HomeQueries.MealRow::mealType).collect(Collectors.toSet());
        Stream<MealType> missing = MAIN_MEALS.stream().filter(t -> !recorded.contains(t));
        return new HomeView.Today(items.size(), items, missing.toList());
    }

    /** 경과 분 내림. 미래 시각의 식사는 0. */
    static int minutesSince(OffsetDateTime eatenAt, OffsetDateTime now) {
        long seconds = Duration.between(eatenAt.toInstant(), now.toInstant()).getSeconds();
        return (int) Math.max(0, Math.floorDiv(seconds, 60));
    }

    private static OffsetDateTime kstMidnight(LocalDate day) {
        return day.atStartOfDay(PythonTime.KST).toOffsetDateTime();
    }
}
