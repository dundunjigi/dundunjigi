package com.dundunjigi.be.worker;

import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.ClaimedTask;
import java.util.Map;

/**
 * 작업 하나의 모양 — Python {@code worker/job.py}. C 는 load 가 넘기는 순수 데이터(record), R 은 검증한 AI 응답이다.
 *
 * <p>{@link #callAi} 는 트랜잭션도 커넥션도 없다. 그래서 {@link #load} 가 넘기는 값은 엔티티가 아니라 순수 데이터여야 한다.
 */
public interface Job<C, R> {

    String type();

    /** 읽기 트랜잭션 안(큐가 롤백한다). AI 가 필요 없으면 {@link Skip}, 아니면 C. */
    Object load(ClaimedTask task);

    /** 트랜잭션 · 커넥션 없음. */
    R callAi(C ctx, AiClient ai);

    /** complete 트랜잭션 안. 반환값이 {@code task_queue.result} 다(null 허용). 직접 커밋하지 않는다. */
    Map<String, Object> apply(ClaimedTask task, C ctx, R response);

    /** callAi 가 실패했을 때. 도메인에 실패를 남겨야 하면 재정의한다. 기본은 다시 던진다(큐가 실패로 기록한다). */
    default Map<String, Object> onAiError(ClaimedTask task, C ctx, RuntimeException exc) {
        throw exc;
    }
}
