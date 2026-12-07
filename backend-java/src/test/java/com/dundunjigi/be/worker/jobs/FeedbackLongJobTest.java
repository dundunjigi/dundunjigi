package com.dundunjigi.be.worker.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;

import com.dundunjigi.be.domain.feedback.FeedbackPeriodType;
import com.dundunjigi.be.domain.feedback.LongFeedbackTask;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.ai.AiUnavailableException;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.QueueProperties;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.service.insight.FeedbackLongWorkerService;
import com.dundunjigi.be.support.IntegrationTest;
import com.dundunjigi.be.worker.Heartbeat;
import com.dundunjigi.be.worker.JobRegistry;
import com.dundunjigi.be.worker.WorkerLoop;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.json.JsonMapper;

class FeedbackLongJobTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired TaskQueue queue;
    @Autowired JdbcTemplate jdbc;
    @Autowired JobRegistry registry;
    @Autowired FeedbackLongWorkerService service;
    @TempDir Path tmp;

    private final UUID user = UUID.randomUUID();
    private final UUID snapshot = UUID.randomUUID();

    @BeforeEach
    void seedUser() {
        jdbc.update("insert into users (id, nickname, height_cm, baseline_meal_kcal) values (?, 'test', 175, 500)", user);
        jdbc.update("insert into medication_snapshots (id, user_id, stage) values (?, ?, 'MAINTENANCE')", snapshot, user);
    }

    @AfterEach
    void cleanUser() {
        jdbc.update("delete from task_queue where type = ? and payload ->> 'userId' = ?",
                LongFeedbackTask.TYPE, user.toString());
        jdbc.update("delete from users where id = ?", user);
    }

    @Test
    void registeredUnderThePythonTaskType() {
        assertThat(registry.types()).contains("feedback.long");
    }

    @Test
    void loadRequiresTheQueueTransaction() {
        assertThatThrownBy(() -> service.load(user, FeedbackPeriodType.WEEKLY,
                LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-07")))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aiFailureReturnsTheTaskToTheQueueWithoutWriting() {
        for (int day = 1; day <= 3; day++) {
            evaluatedMeal(OffsetDateTime.parse("2026-09-0" + day + "T12:00:00+09:00"));
        }
        UUID id = UUID.randomUUID();
        jdbc.update("insert into task_queue (id, type, payload) values (?, ?, ?::jsonb)", id, LongFeedbackTask.TYPE,
                JSON.writeValueAsString(Map.of("userId", user.toString(), "periodType", "WEEKLY",
                        "periodStart", "2026-09-01", "periodEnd", "2026-09-07")));
        Lease lease = queue.claim(Set.of(LongFeedbackTask.TYPE)).orElseThrow();
        assertThat(lease.task().id()).isEqualTo(id);
        AiClient ai = mock(AiClient.class, invocation -> {
            assertThat(invocation.getMethod().getName()).isEqualTo("longFeedback");
            throw new AiUnavailableException("boom");
        });
        var loop = new WorkerLoop(queue, ai, registry, new QueueProperties(0.05, 3, 30, 120, 1, ""),
                new Heartbeat(tmp.resolve("heartbeat")));

        AiUnavailableException failure = catchThrowableOfType(AiUnavailableException.class,
                () -> loop.processOne(lease));
        assertThat(failure).isNotNull();
        queue.fail(lease, failure);

        assertThat(jdbc.queryForObject("select status::text from task_queue where id = ?", String.class, id))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select count(*) from long_term_feedbacks where user_id = ?",
                Integer.class, user)).isZero();
    }

    private void evaluatedMeal(OffsetDateTime eatenAt) {
        UUID meal = UUID.randomUUID();
        jdbc.update("insert into meals (id, user_id, medication_snapshot_id, meal_type, eaten_at, status,"
                + " raw_text) values (?, ?, ?, 'LUNCH', ?, 'EVALUATED', 'test meal')", meal, user, snapshot, eatenAt);
        jdbc.update("insert into qqs_evaluations (id, meal_id, stage_at_evaluation, quantity_score, quality_score,"
                + " satiety_score) values (gen_random_uuid(), ?, 'MAINTENANCE', 80, 70, 60)", meal);
    }
}
