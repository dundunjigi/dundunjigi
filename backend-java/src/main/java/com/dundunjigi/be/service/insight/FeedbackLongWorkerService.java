package com.dundunjigi.be.service.insight;

import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.domain.meal.MealScores;
import com.dundunjigi.be.repository.DashboardQueries;
import com.dundunjigi.be.repository.LongTermFeedbackRepository;
import com.dundunjigi.be.repository.LongTermFeedbackRepository.Source;
import com.dundunjigi.be.repository.MealListQueries;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** feedback.long 의 DB 단계. 정본 backend/app/worker/jobs/feedback_long.py. 커밋은 큐가 DONE 과 함께 한다. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class FeedbackLongWorkerService {

    /** 점수 있는 날이 이보다 적으면 AI 를 부르지 않고 같은 창의 행을 지운다. */
    private static final int MIN_SCORED_DAYS = 3;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Logger log = LoggerFactory.getLogger("worker.feedback_long");

    private final DashboardQueries scores;
    private final MealListQueries meals;
    private final LongTermFeedbackRepository feedbacks;

    public FeedbackLongWorkerService(DashboardQueries scores, MealListQueries meals,
                                     LongTermFeedbackRepository feedbacks) {
        this.scores = scores;
        this.meals = meals;
        this.feedbacks = feedbacks;
    }

    /** @param request null 이면 데이터 부족 */
    public record Context(UUID userId, FeedbackPeriodType periodType, LocalDate periodStart, LocalDate periodEnd,
                          int dayCount, List<Map<String, Object>> series, List<UUID> sourceIds,
                          Map<String, Object> request) {}

    public Context load(UUID userId, FeedbackPeriodType type, LocalDate start, LocalDate end) {
        LocalDate from = type == FeedbackPeriodType.ALL ? null : start;
        List<DashboardQueries.Grouped> days = scores
                .dailyScores(userId, from == null ? null : kstMidnight(from), kstMidnight(end.plusDays(1))).stream()
                .filter(row -> row.averages().quantity() != null && row.averages().quality() != null
                        && row.averages().satiety() != null)
                .toList();
        if (days.size() < MIN_SCORED_DAYS) {
            return new Context(userId, type, start, end, days.size(), List.of(), List.of(), null);
        }
        List<Map<String, Object>> series = days.stream().map(FeedbackLongWorkerService::point).toList();
        List<Source> sources = feedbacks.periodSources(userId, from, end);

        String lastDay = days.getLast().key();
        LocalDate last = LocalDate.parse(lastDay);
        MedicationStage stage = meals.dayStages(userId, kstMidnight(last), kstMidnight(last.plusDays(1))).get(lastDay);
        if (stage == null) {
            throw new IllegalStateException("날짜의 대표 단계가 없다");
        }

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("userId", userId.toString());
        request.put("periodType", type.name());
        // ALL 의 period_start 는 키 고정값이다 — AI 에는 점수 있는 첫 날을 보낸다
        request.put("periodStart", from == null ? days.getFirst().key() : start.toString());
        request.put("periodEnd", end.toString());
        request.put("stage", stage.name());
        request.put("series", series);
        request.put("dailySummaries", sources.stream().map(Source::summary).toList());
        return new Context(userId, type, start, end, days.size(), series,
                sources.stream().map(Source::dailyFeedbackId).toList(), request);
    }

    public Map<String, Object> apply(Context ctx, Map<String, Object> response) {
        if (response == null) {
            feedbacks.delete(ctx.userId(), ctx.periodType(), ctx.periodStart());
            log.info("장기 피드백 데이터 부족 userId={} periodType={} periodStart={} dayCount={}",
                    ctx.userId(), ctx.periodType(), ctx.periodStart(), ctx.dayCount());
            return null;
        }
        String trendSummary = text(response, "trendSummary");
        String recommendation = text(response, "recommendation");
        String modelVersion = text(response, "modelVersion");
        SafetyStatus safety = SafetyStatus.fromAi(response.get("safetyStatus"));
        UUID id = feedbacks.upsert(ctx.userId(), ctx.periodType(), ctx.periodStart(), ctx.periodEnd(), trendSummary,
                recommendation, JSON.writeValueAsString(Map.of("series", ctx.series())), modelVersion, safety);
        feedbacks.replaceSources(id, ctx.sourceIds());
        log.info("장기 피드백 완료 userId={} periodType={} safetyStatus={}", ctx.userId(), ctx.periodType(), safety);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("longTermFeedbackId", id.toString());
        result.put("dayCount", ctx.series().size());
        result.put("sourceCount", ctx.sourceIds().size());
        return result;
    }

    private static Map<String, Object> point(DashboardQueries.Grouped day) {
        var average = day.averages();
        MealScores rounded = MealScores.of(average.quantity(), average.quality(), average.satiety());
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("date", day.key());
        point.put("quantity", rounded.quantity());
        point.put("quality", rounded.quality());
        point.put("satiety", rounded.satiety());
        return point;
    }

    /**
     * 키가 없으면 실패. 스칼라 값은 Python 이 VARCHAR 로 넣는 것처럼 바꾼다. 객체는 양쪽 다 넣지 못한다.
     * 배열은 Python 이 {@code '{a,b}'} 같은 Postgres 리터럴로 저장하지만 Java 는 일부러 거절한다
     * — AI 계약은 문자열이고, 깨진 문장을 저장하는 것보다 재시도가 낫다.
     */
    private String text(Map<String, Object> response, String key) {
        if (!response.containsKey(key)) {
            throw new IllegalArgumentException("AI response missing " + key);
        }
        Object value = response.get(key);
        if (value == null || value instanceof String) {
            return (String) value;
        }
        // JSON 실수(HttpAiClient 는 BigDecimal 로 읽는다) — Python 에서는 float 다
        if (value instanceof BigDecimal decimal) {
            return feedbacks.float8Text(decimal.doubleValue());
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        throw new IllegalArgumentException("Invalid AI " + key);
    }

    private static OffsetDateTime kstMidnight(LocalDate day) {
        return day.atStartOfDay(PythonTime.KST).toOffsetDateTime();
    }
}
