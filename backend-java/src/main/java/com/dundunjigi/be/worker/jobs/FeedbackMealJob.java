package com.dundunjigi.be.worker.jobs;

import com.dundunjigi.be.core.auth.PythonUuid;
import com.dundunjigi.be.domain.feedback.FeedbackTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.service.meal.FeedbackMealWorkerService;
import com.dundunjigi.be.service.meal.FeedbackMealWorkerService.Context;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import com.dundunjigi.be.worker.Job;
import com.dundunjigi.be.worker.Skip;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Java port of backend/app/worker/jobs/feedback_meal.py. */
@Component
public class FeedbackMealJob implements Job<Context, Map<String, Object>> {

    private final FeedbackMealWorkerService meals;
    private final NutritionSearchService nutrition;

    public FeedbackMealJob(FeedbackMealWorkerService meals, NutritionSearchService nutrition) {
        this.meals = meals;
        this.nutrition = nutrition;
    }

    @Override
    public String type() {
        return FeedbackTask.TYPE;
    }

    @Override
    public Object load(ClaimedTask task) {
        UUID mealId = PythonUuid.parse((String) task.payload().get("mealId"));
        Context ctx = meals.load(mealId, nutrition::resolveByFoodRefId);
        return ctx.skipReason() == null ? ctx : new Skip(Map.of("skipped", ctx.skipReason()));
    }

    @Override
    public Map<String, Object> callAi(Context ctx, AiClient ai) {
        return ai.shortFeedback(ctx.request());
    }

    @Override
    public Map<String, Object> apply(ClaimedTask task, Context ctx, Map<String, Object> response) {
        return meals.apply(ctx, response);
    }
}
