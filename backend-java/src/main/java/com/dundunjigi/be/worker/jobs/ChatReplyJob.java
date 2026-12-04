package com.dundunjigi.be.worker.jobs;

import com.dundunjigi.be.core.auth.PythonUuid;
import com.dundunjigi.be.domain.chat.ChatReplyTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import com.dundunjigi.be.service.chat.ChatReplyWorkerService;
import com.dundunjigi.be.service.chat.ChatReplyWorkerService.Context;
import com.dundunjigi.be.worker.Job;
import com.dundunjigi.be.worker.Skip;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Java port of backend/app/worker/jobs/chat_reply.py. AI 실패는 재시도하지 않고 답변을 FAILED 로 닫는다. */
@Component
public class ChatReplyJob implements Job<Context, Map<String, Object>> {

    private final ChatReplyWorkerService replies;

    public ChatReplyJob(ChatReplyWorkerService replies) {
        this.replies = replies;
    }

    @Override
    public String type() {
        return ChatReplyTask.TYPE;
    }

    @Override
    public Object load(ClaimedTask task) {
        Context ctx = replies.load(PythonUuid.parse((String) task.payload().get("messageId")), task.attempts());
        return ctx.skip() ? new Skip(Map.of("skipped", "NOT_GENERATING")) : ctx;
    }

    @Override
    public Map<String, Object> callAi(Context ctx, AiClient ai) {
        return ctx.failReason() == null ? ai.chat(ctx.request()) : null;
    }

    @Override
    public Map<String, Object> apply(ClaimedTask task, Context ctx, Map<String, Object> response) {
        return replies.apply(ctx, response);
    }

    /** 예외 메시지에 AI 응답 일부가 섞일 수 있어 타입 이름만 남긴다. */
    @Override
    public Map<String, Object> onAiError(ClaimedTask task, Context ctx, RuntimeException exc) {
        return replies.aiFailed(ctx, "AI_ERROR:" + exc.getClass().getSimpleName());
    }
}
