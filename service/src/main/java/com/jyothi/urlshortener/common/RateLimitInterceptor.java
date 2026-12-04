package com.jyothi.urlshortener.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies {@link ClientRateLimiter} per client IP. Which paths it covers is decided in
 * {@link WebConfig}; this class additionally limits only POST.
 *
 * <p>The client IP is {@code request.getRemoteAddr()}, which honours
 * {@code server.forward-headers-strategy} behind a trusted proxy. It is used only as an in-memory
 * key and is never logged.
 */
class RateLimitInterceptor implements HandlerInterceptor {

    static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);

    private final ClientRateLimiter limiter;

    RateLimitInterceptor(ClientRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        ClientRateLimiter.Decision decision = limiter.tryConsume(request.getRemoteAddr());
        if (!decision.allowed()) {
            log.info("Rate limit exceeded on {} {}", request.getMethod(), request.getRequestURI());
            // Rendered as a 429 ProblemDetail by GlobalExceptionHandler.
            throw new RateLimitExceededException(decision.retryAfterSeconds());
        }
        response.setHeader(REMAINING_HEADER, Long.toString(decision.remaining()));
        return true;
    }
}
