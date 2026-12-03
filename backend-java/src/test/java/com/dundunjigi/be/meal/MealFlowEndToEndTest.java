package com.dundunjigi.be.meal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.when;

import com.dundunjigi.be.contract.Multipart;
import com.dundunjigi.be.infra.ai.AiClient;
import com.dundunjigi.be.infra.queue.Lease;
import com.dundunjigi.be.infra.queue.TaskQueue;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.support.AlembicPostgres;
import com.dundunjigi.be.worker.WorkerLoop;
import com.dundunjigi.be.worker.jobs.AnalyzeMealJob;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "storage.type=local")
class MealFlowEndToEndTest {

    @TempDir static Path media;
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkerLoop worker;
    @Autowired TaskQueue queue;
    @Autowired FileStorage storage;
    @MockitoBean AiClient ai;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        AlembicPostgres.register(properties);
        properties.add("storage.local-dir", () -> media.toString());
    }

    @Test
    void uploadedPhotoIsAnalyzedAndUserCorrectionStartsRecalculation() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, nickname, height_cm, baseline_meal_kcal) VALUES (?, '식사', 170, 600)", user);
        byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0};
        Multipart photo = Multipart.builder().field("mealType", "LUNCH").field("eatenAt", "2026-10-24T12:30:00+09:00")
                .file("image", "lunch.jpg", "image/jpeg", jpeg).build();
        HttpClient http = HttpClient.newHttpClient();
        URI meals = URI.create("http://127.0.0.1:" + port + "/api/v1/meals");
        var created = http.send(HttpRequest.newBuilder(meals).header("X-User-Id", user.toString())
                        .header("Content-Type", photo.contentType()).POST(HttpRequest.BodyPublishers.ofByteArray(photo.body()))
                        .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
        UUID meal = UUID.fromString(JsonMapper.builder().build().readTree(created.body()).at("/data/mealId").asString());
        String imageKey = jdbc.queryForObject("SELECT image_key FROM meals WHERE id = ?", String.class, meal);
        assertThat(Files.readAllBytes(media.resolve(imageKey))).isEqualTo(jpeg);

        when(ai.analyzeMeal(anyMap())).thenAnswer(call -> {
            Map<String, Object> request = call.getArgument(0);
            assertThat(request).containsEntry("imageUrl", storage.url(imageKey)).containsEntry("mealId", meal.toString());
            return Map.of("mealId", meal.toString(), "modelVersion", "test", "safetyStatus", "SAFE",
                    "items", List.of(recognized("도시락주먹밥"), recognized("도시락달걀")));
        });
        // 공유 테스트 DB 에 이전 테스트의 대기 작업이 있어도 이번 HTTP 요청이 만든 작업을 먼저 집는다.
        assertThat(jdbc.update("UPDATE task_queue SET next_run_at = 'epoch' WHERE next_run_at <= now()"
                        + " AND type = ? AND payload->>'mealId' = ?",
                AnalyzeMealJob.TYPE, meal.toString())).isOne();
        Lease lease = queue.claim(Set.of(AnalyzeMealJob.TYPE)).orElseThrow();
        assertThat(lease.task().payload()).containsEntry("mealId", meal.toString());
        worker.processOne(lease);
        assertThat(jdbc.queryForObject("SELECT status::text FROM meals WHERE id = ?", String.class, meal))
                .isEqualTo("REVIEW_REQUIRED");
        assertThat(jdbc.queryForList("SELECT original_food_name FROM meal_items WHERE meal_id = ? AND source = 'MODEL'",
                String.class, meal)).containsExactlyInAnyOrder("도시락주먹밥", "도시락달걀");

        UUID item = jdbc.queryForObject("SELECT id FROM meal_items WHERE meal_id = ? AND original_food_name = ?",
                UUID.class, meal, "도시락주먹밥");
        String patch = """
                {"items":[{"itemId":"%s","displayName":"참깨주먹밥","amount":100,"unit":"g"}]}
                """.formatted(item);
        var edited = http.send(HttpRequest.newBuilder(URI.create(meals + "/" + meal + "/items"))
                        .header("X-User-Id", user.toString()).header("Content-Type", "application/json")
                        .method("PATCH", HttpRequest.BodyPublishers.ofString(patch)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(edited.statusCode()).as(edited.body()).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT corrected_value->>'displayName' FROM user_corrections WHERE meal_item_id = ?",
                String.class, item)).containsExactly("참깨주먹밥");
        assertThat(jdbc.queryForObject("SELECT status = 'ANALYZING' AND is_recalculation FROM meals WHERE id = ?",
                Boolean.class, meal)).isTrue();
    }

    private static Map<String, Object> recognized(String name) {
        return Map.of("originalFoodName", name, "estimatedAmount", 100, "unit", "g", "confidence", 0.85);
    }
}
