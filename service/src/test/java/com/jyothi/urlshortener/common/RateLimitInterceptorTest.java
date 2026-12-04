package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitInterceptorTest {

    private final ClientRateLimiter limiter = new ClientRateLimiter(new RateLimitProperties(
            new RateLimitProperties.Limit(1, Duration.ofMinutes(1)), 100, Duration.ofMinutes(10)));
    private final RateLimitInterceptor interceptor = new RateLimitInterceptor(limiter);

    @Test
    void allowedPostGetsRemainingHeader() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request("POST", "203.0.113.7"), response, new Object())).isTrue();
        assertThat(response.getHeader(RateLimitInterceptor.REMAINING_HEADER)).isEqualTo("0");
    }

    @Test
    void deniedPostThrows429WithRetryAfter() {
        interceptor.preHandle(request("POST", "203.0.113.7"), new MockHttpServletResponse(), new Object());

        assertThatThrownBy(() -> interceptor.preHandle(
                request("POST", "203.0.113.7"), new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(429);
                    assertThat(e.getHeaders().getFirst("Retry-After")).isEqualTo("60");
                    assertThat(e.getMessage()).doesNotContain("203.0.113.7");
                });
    }

    @Test
    void nonPostRequestsAreNotLimitedAndUseNoTokens() {
        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(request("GET", "203.0.113.7"), response, new Object())).isTrue();
            assertThat(response.getHeader(RateLimitInterceptor.REMAINING_HEADER)).isNull();
        }
        assertThat(interceptor.preHandle(request("POST", "203.0.113.7"), new MockHttpServletResponse(), new Object()))
                .isTrue();
    }

    private static MockHttpServletRequest request(String method, String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/v1/links");
        request.setRemoteAddr(ip);
        return request;
    }
}
