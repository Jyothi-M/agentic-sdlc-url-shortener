package com.jyothi.urlshortener.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers cross-cutting MVC interceptors. Feature packages don't know about them.
 *
 * <p>Rate limiting covers only link creation. Redirects and stats are never limited.
 */
@Configuration(proxyBeanMethods = false)
class WebConfig implements WebMvcConfigurer {

    /** Link creation endpoint (POST). Matched exactly, so {@code /api/v1/links/{code}...} is not limited. */
    static final String CREATE_LINKS_PATH = "/api/v1/links";

    private final ClientRateLimiter createLinksLimiter;

    WebConfig(ClientRateLimiter createLinksLimiter) {
        this.createLinksLimiter = createLinksLimiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitInterceptor(createLinksLimiter)).addPathPatterns(CREATE_LINKS_PATH);
    }

    @Configuration(proxyBeanMethods = false)
    static class RateLimiterConfig {

        @Bean
        ClientRateLimiter createLinksLimiter(RateLimitProperties properties) {
            return new ClientRateLimiter(properties);
        }
    }
}
