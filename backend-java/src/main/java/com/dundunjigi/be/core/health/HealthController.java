package com.dundunjigi.be.core.health;

import com.dundunjigi.be.core.config.AppProperties;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Python {@code backend/app/main.py} 의 /health · /health/ready 와 같다. 응답 래퍼를 쓰지 않는다.
 *
 * <p>/health 는 DB 를 보지 않는다(Caddy · 배포 워크플로가 키 없이 부른다). /health/ready 는 select 1 까지 해서
 * Blue/Green 이 DB 에 못 붙는 api 로 전환하지 않게 한다.
 */
@RestController
public class HealthController {

    private final JdbcTemplate jdbc;
    private final AppProperties app;

    public HealthController(JdbcTemplate jdbc, AppProperties app) {
        this.jdbc = jdbc;
        this.app = app;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse("ok", blankToNull(app.version()), blankToNull(app.gitSha()));
    }

    @GetMapping("/health/ready")
    public ResponseEntity<Map<String, String>> ready() {
        try {
            jdbc.queryForObject("select 1", Integer.class);
        } catch (DataAccessException e) {
            return ResponseEntity.status(503).body(Map.of("status", "unavailable"));
        }
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
