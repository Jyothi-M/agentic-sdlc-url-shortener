package com.jyothi.orchestrator.common;

import java.time.Instant;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CommonConfig {

    @Bean
    public AppClock appClock(AppProperties props) {
        String fixedAt = props.clock().fixedAt();
        return fixedAt == null || fixedAt.isBlank() ? AppClock.system() : new AppClock(Instant.parse(fixedAt));
    }
}
