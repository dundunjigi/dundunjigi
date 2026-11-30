package com.dundunjigi.be.core.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 서버 "지금". Python datetime.now(timezone.utc) 자리 — 테스트에서 고정 시계로 바꿀 수 있게 빈으로 둔다. */
@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
