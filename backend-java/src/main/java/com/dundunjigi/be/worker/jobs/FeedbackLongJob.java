package com.dundunjigi.be.worker.jobs;

import com.dundunjigi.be.core.auth.PythonUuid;
import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.LongFeedbackTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.service.insight.FeedbackLongWorkerService;
import com.dundunjigi.be.service.insight.FeedbackLongWorkerService.Context;
import com.dundunjigi.be.worker.Job;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Java port of backend/app/worker/jobs/feedback_long.py. 데이터가 부족하면 AI 없이 apply 가 행을 지운다. */
@Component
public class FeedbackLongJob implements Job<Context, Map<String, Object>> {

    private final FeedbackLongWorkerService feedbacks;

    public FeedbackLongJob(FeedbackLongWorkerService feedbacks) {
        this.feedbacks = feedbacks;
    }

    @Override
    public String type() {
        return LongFeedbackTask.TYPE;
    }

    @Override
    public Object load(ClaimedTask task) {
        Map<String, Object> payload = task.payload();
        return feedbacks.load(PythonUuid.parse((String) payload.get("userId")),
                FeedbackPeriodType.valueOf((String) payload.get("periodType")),
                LocalDate.parse((String) payload.get("periodStart")),
                LocalDate.parse((String) payload.get("periodEnd")));
    }

    @Override
    public Map<String, Object> callAi(Context ctx, AiClient ai) {
        return ctx.request() == null ? null : ai.longFeedback(ctx.request());
    }

    @Override
    public Map<String, Object> apply(ClaimedTask task, Context ctx, Map<String, Object> response) {
        return feedbacks.apply(ctx, response);
    }
}
