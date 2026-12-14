package com.dundunjigi.be.core.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DataSourceConfig {

    /**
     * SQLAlchemy 의 pool_size(상시) + max_overflow(추가) 를 Hikari 의 minimumIdle · maximumPoolSize 로 옮긴다.
     * 워커 스레드 수가 이 합을 넘지 않는지는 {@code WorkerChecks} 가 기동 시 검사한다.
     */
    @Bean
    public HikariDataSource dataSource(DbProperties db) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:postgresql://" + db.url());
        ds.setUsername(db.user());
        ds.setPassword(db.password());
        ds.setMinimumIdle(db.poolSize());
        ds.setMaximumPoolSize(db.poolSize() + db.maxOverflow());
        // DB 장애 때 요청 스레드를 기본 30초 동안 붙잡지 않게 한다. compose healthcheck(3초)는 이보다 먼저
        // 시간 초과로 실패하므로 unhealthy 판정은 그쪽이 낸다 — 이 값은 스레드 · 커넥션 대기를 끊는 상한이다.
        ds.setConnectionTimeout(5_000);
        ds.setPoolName("be-java");
        // 서버 오류 상세(Detail: Key (col)=(value))에 컬럼 값이 실리므로 드라이버가 메시지에 붙이지 않게 한다.
        ds.addDataSourceProperty("logServerErrorDetail", "false");
        return ds;
    }
}
