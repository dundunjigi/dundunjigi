package com.dundunjigi.be.service.meal;

import static org.assertj.core.api.Assertions.assertThat;

import com.dundunjigi.be.domain.meal.MealStatus;
import com.dundunjigi.be.support.IntegrationTest;
import java.sql.Connection;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class MealItemConcurrentDeleteTest extends IntegrationTest {

    @Autowired MealService meals;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired TransactionTemplate transactions;

    @RepeatedTest(10)
    void bothDeletesCommitWhenBothRequestsReadTheItem() throws Exception {
        UUID user = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        UUID meal = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, nickname, height_cm, baseline_meal_kcal) VALUES (?, '식사', 170, 600)", user);
        jdbc.update("INSERT INTO medication_snapshots (id, user_id, stage) VALUES (?, ?, 'MAINTENANCE')", snapshot, user);
        jdbc.update("INSERT INTO meals (id, user_id, medication_snapshot_id, meal_type, eaten_at, status, raw_text)"
                + " VALUES (?, ?, ?, 'LUNCH', now(), 'REVIEW_REQUIRED', '참깨주먹밥')", meal, user, snapshot);
        jdbc.update("INSERT INTO meal_items (id, meal_id, original_food_name, display_name, confirmed_amount, confirmed_unit, source)"
                + " VALUES (?, ?, '참깨주먹밥', '참깨주먹밥', 100, 'g', 'USER')", item, meal);

        // 행 잠금은 읽기는 허용하고 DELETE 만 막는다. 두 요청이 모두 항목을 읽고 DELETE 에 도착한 뒤 풀어
        // 스레드 스케줄링에 따라 순차 삭제(두 번째는 404)가 되는 것을 피한다.
        String session = "delete-" + item;
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try (Connection gate = dataSource.getConnection()) {
            gate.setAutoCommit(false);
            try (var lock = gate.prepareStatement("SELECT id FROM meal_items WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, item);
                try (var result = lock.executeQuery()) {
                    assertThat(result.next()).isTrue();
                }
            }
            Callable<MealItemDeleted> delete = () -> {
                start.await();
                return transactions.execute(status -> {
                    jdbc.queryForObject("SELECT set_config('application_name', ?, true)", String.class, session);
                    return meals.deleteItem(user, meal, item);
                });
            };
            var first = pool.submit(delete);
            var second = pool.submit(delete);
            start.countDown();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            int waiting;
            do {
                waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE application_name = ?"
                        + " AND wait_event_type = 'Lock'", Integer.class, session);
                if (waiting < 2) {
                    Thread.sleep(10);
                }
            } while (waiting < 2 && System.nanoTime() < deadline);
            gate.rollback();
            var expected = new MealItemDeleted(MealStatus.ANALYZING, true);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
            assertThat(waiting).as("두 DELETE 트랜잭션이 모두 행 잠금을 기다림").isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM meal_items WHERE meal_id = ?", Integer.class, meal)).isZero();
        assertThat(jdbc.queryForObject("SELECT status = 'ANALYZING' AND is_recalculation FROM meals WHERE id = ?",
                Boolean.class, meal)).isTrue();
    }
}
