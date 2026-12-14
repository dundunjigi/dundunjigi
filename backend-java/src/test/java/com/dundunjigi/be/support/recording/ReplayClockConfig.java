package com.dundunjigi.be.support.recording;

import java.time.Clock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 앱의 "지금"을 {@link Recordings#clock()} 으로 바꾼다. */
@TestConfiguration(proxyBeanMethods = false)
public class ReplayClockConfig {

    @Bean
    @Primary
    Clock replayClock() {
        return Recordings.clock();
    }
}
