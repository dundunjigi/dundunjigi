package com.dundunjigi.be.service.dashboard;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.domain.meal.MealType;
import com.dundunjigi.be.repository.DashboardQueries;
import com.dundunjigi.be.repository.DashboardQueries.Averages;
import com.dundunjigi.be.repository.DashboardQueries.StageRow;
import com.dundunjigi.be.repository.MealListQueries;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 날짜별 추이와 기간 평균. 정본 backend/app/services/dashboard.py. 사용자 존재는 확인하지 않는다 (Python 과 같다). */
@Service
public class DashboardService {

    private final DashboardQueries queries;
    private final MealListQueries meals;
    private final Clock clock;

    public DashboardService(DashboardQueries queries, MealListQueries meals, Clock clock) {
        this.queries = queries;
        this.meals = meals;
        this.clock = clock;
    }

    /** @param period {@code 7d} · {@code 28d} · {@code all} — 컨트롤러가 검증한 값 */
    @Transactional(readOnly = true)
    public DashboardView dashboard(UUID userId, String period) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), PythonTime.KST);
        LocalDate from = periodStart(period, today);
        OffsetDateTime start = from == null ? null : kstMidnight(from);
        OffsetDateTime end = kstMidnight(today.plusDays(1));

        List<DashboardQueries.Grouped> daily = queries.dailyScores(userId, start, end);
        Map<String, MedicationStage> stageByDay = meals.dayStages(userId, start, end);
        List<DashboardView.SeriesPoint> series = new ArrayList<>(daily.size());
        for (DashboardQueries.Grouped row : daily) {
            MedicationStage stage = stageByDay.get(row.key());
            if (stage == null) {
                // 두 문장 사이에 daily 에 이미 담긴 날의 식사가 모두 삭제된 경우.
                // Python 은 KeyError(500) 다 — null 단계를 내보내지 않는다.
                throw new IllegalStateException("날짜의 대표 단계가 없다");
            }
            MealScores s = scores(row.averages());
            series.add(new DashboardView.SeriesPoint(LocalDate.parse(row.key()), stage, s.quantity(), s.quality(),
                    s.satiety()));
        }

        MealScores averages = scores(queries.periodAverages(userId, start, end));

        Map<MealType, MealScores> byMealType = new LinkedHashMap<>();
        for (DashboardQueries.MealTypeRow row : queries.mealTypeAverages(userId, start, end)) {
            byMealType.put(row.mealType(), scores(row.averages()));
        }

        List<DashboardView.MonthlyAverage> monthly = queries.monthlyAverages(userId).stream().map(row -> {
            MealScores s = scores(row.averages());
            return new DashboardView.MonthlyAverage(row.key(), s.quantity(), s.quality(), s.satiety());
        }).toList();

        List<DashboardView.WeightPoint> weights = queries.weightSeries(userId, start, end).stream()
                .map(row -> new DashboardView.WeightPoint(row.date(), row.weightKg().doubleValue()))
                .toList();

        return new DashboardView(new DashboardView.Period(period, from, today), series, averages, byMealType, monthly,
                weights, stageChanges(queries.medicationStages(userId), from));
    }

    /** _resolve_period — 오늘을 포함한 시작일. {@code all} 이면 null. */
    static LocalDate periodStart(String period, LocalDate today) {
        return switch (period) {
            case "7d" -> today.minusDays(6);
            case "28d" -> today.minusDays(27);
            case "all" -> null;
            default -> throw new IllegalArgumentException("알 수 없는 period");
        };
    }

    /** _compute_stage_changes — 인접 기록의 단계가 달라진 지점. {@code from} 이전만 거르고 상한은 두지 않는다. */
    static List<DashboardView.StageChange> stageChanges(List<StageRow> records, LocalDate from) {
        List<DashboardView.StageChange> changes = new ArrayList<>();
        for (int i = 1; i < records.size(); i++) {
            StageRow prev = records.get(i - 1);
            StageRow curr = records.get(i);
            if (prev.stage() == curr.stage() || (from != null && curr.effectiveFrom().isBefore(from))) {
                continue;
            }
            changes.add(new DashboardView.StageChange(curr.effectiveFrom(), prev.stage(), curr.stage()));
        }
        return changes;
    }

    private static MealScores scores(Averages a) {
        return MealScores.of(a.quantity(), a.quality(), a.satiety());
    }

    private static OffsetDateTime kstMidnight(LocalDate day) {
        return day.atStartOfDay(PythonTime.KST).toOffsetDateTime();
    }
}
