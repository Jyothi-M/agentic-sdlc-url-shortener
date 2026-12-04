package com.jyothi.urlshortener.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables {@code @Async}. Methods run on Spring Boot's auto-configured
 * {@code applicationTaskExecutor}, sized under {@code spring.task.execution} in application.yml.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
class AsyncConfig {
}
