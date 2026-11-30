package com.dundunjigi.be.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class DataSourceConfigTest {

    @Configuration
    @EnableConfigurationProperties(DbProperties.class)
    @Import(DataSourceConfig.class)
    static class Wiring {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class);

    @Test
    void boot_fails_when_db_url_is_missing() {
        runner.withPropertyValues("db.user=u", "db.password=p", "db.pool-size=5", "db.max-overflow=10")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void boot_fails_when_password_is_blank() {
        runner.withPropertyValues("db.url=localhost:5433/x", "db.user=u", "db.password=", "db.pool-size=5", "db.max-overflow=10")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void pool_matches_sqlalchemy_pool_size_plus_overflow() {
        runner.withPropertyValues("db.url=localhost:5433/glp1_dev", "db.user=u", "db.password=p",
                        "db.pool-size=5", "db.max-overflow=10")
                .run(ctx -> {
                    HikariDataSource ds = ctx.getBean(HikariDataSource.class);
                    assertThat(ds.getJdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5433/glp1_dev");
                    assertThat(ds.getUsername()).isEqualTo("u");
                    assertThat(ds.getMinimumIdle()).isEqualTo(5);
                    assertThat(ds.getMaximumPoolSize()).isEqualTo(15);
                    assertThat(ds.getDataSourceProperties().getProperty("logServerErrorDetail")).isEqualTo("false");
                });
    }
}
