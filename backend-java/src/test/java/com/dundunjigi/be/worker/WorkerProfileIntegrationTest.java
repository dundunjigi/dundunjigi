package com.dundunjigi.be.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.support.AlembicPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * worker 프로파일: 웹 서버 없이 뜨고 WorkerRunner 가 있다. autostart=false 라 검사만 하고 돌아온다.
 * meal.analyze 는 실제 {@code AnalyzeMealJob} 빈이 맡는다 (WorkerChecks 가 타입마다 작업이 있는지 본다).
 */
@SpringBootTest(
        properties = {
            "spring.profiles.active=worker",
            "queue.java-task-types=meal.analyze",
            "queue.worker-threads=1",
            "worker.autostart=false",
            "spring.main.web-application-type=none"
        })
class WorkerProfileIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AlembicPostgres.register(registry);
    }

    @Autowired
    ApplicationContext ctx;

    @Test
    void boots_without_a_web_server_and_has_the_runner() {
        assertThat(ctx).isNotInstanceOf(WebServerApplicationContext.class);
        assertThat(ctx.getBeansOfType(WorkerRunner.class)).hasSize(1);
    }
}
