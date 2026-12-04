package com.jyothi.urlshortener.common;

import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Enables {@code @Async} and defines the executor it runs on.
 *
 * <p>The executor is built by Spring Boot's builder, so it still honours every
 * {@code spring.task.execution.*} setting in application.yml (pool size, bounded queue, graceful
 * shutdown). It is declared here only to add {@code @DependsOn("entityManagerFactory")}: Spring
 * destroys a bean before the beans it depends on, so on shutdown the executor drains its queue
 * while the database is still open. Without this, JPA closes first and queued clicks are lost.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
class AsyncConfig {

    /** Both names are what Boot's own executor uses, so MVC and {@code @Async} pick this one up. */
    @Bean(name = {"applicationTaskExecutor", "taskExecutor"})
    @DependsOn("entityManagerFactory")
    ThreadPoolTaskExecutor applicationTaskExecutor(ThreadPoolTaskExecutorBuilder builder) {
        return builder.build();
    }
}
