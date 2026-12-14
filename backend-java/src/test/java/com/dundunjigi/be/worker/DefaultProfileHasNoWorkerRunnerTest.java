package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class DefaultProfileHasNoWorkerRunnerTest extends IntegrationTest {

    @Autowired
    ApplicationContext ctx;

    @Test
    void default_context_has_no_worker_runner() {
        assertThat(ctx.getBeansOfType(WorkerRunner.class)).isEmpty();
    }
}
