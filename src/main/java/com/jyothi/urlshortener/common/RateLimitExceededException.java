package com.jyothi.urlshortener.common;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The client used up its rate limit. Rendered as 429 with {@code Retry-After} (seconds). */
public class RateLimitExceededException extends ErrorResponseException {

    private final long retryAfterSeconds;

    public RateLimitExceededException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, problem(retryAfterSeconds), null);
        this.retryAfterSeconds = retryAfterSeconds;
        getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
    }

    private static ProblemDetail problem(long retryAfterSeconds) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                "Too many links created from this address. Retry after " + retryAfterSeconds + " seconds.");
        problem.setTitle("Too Many Requests");
        return problem;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    @Override
    public String getMessage() {
        return "Rate limit exceeded; retry after " + retryAfterSeconds + "s";
    }
}
