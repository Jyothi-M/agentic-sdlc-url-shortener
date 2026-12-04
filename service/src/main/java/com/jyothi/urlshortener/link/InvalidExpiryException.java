package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The submitted {@code expiresAt} is malformed, not in the future, or beyond the maximum horizon. Rendered as 400. */
public class InvalidExpiryException extends ErrorResponseException {

    public InvalidExpiryException(String detail) {
        super(HttpStatus.BAD_REQUEST, problem(detail), null);
    }

    private static ProblemDetail problem(String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Invalid expiry");
        return problem;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
