package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Every generated short code collided with an existing one. Rendered as 503 (retryable). */
public class ShortCodeExhaustedException extends ErrorResponseException {

    private final int attempts;

    public ShortCodeExhaustedException(int attempts) {
        super(HttpStatus.SERVICE_UNAVAILABLE, problem(), null);
        this.attempts = attempts;
    }

    private static ProblemDetail problem() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "Could not allocate a unique short code. Please retry.");
        problem.setTitle("Short code unavailable");
        return problem;
    }

    public int getAttempts() {
        return attempts;
    }

    @Override
    public String getMessage() {
        return "Short code collided on all " + attempts + " attempts";
    }
}
