package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The requested custom alias is malformed or reserved. Rendered as 400. */
public class InvalidAliasException extends ErrorResponseException {

    public InvalidAliasException(String detail) {
        super(HttpStatus.BAD_REQUEST, problem(detail), null);
    }

    private static ProblemDetail problem(String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Invalid alias");
        return problem;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
