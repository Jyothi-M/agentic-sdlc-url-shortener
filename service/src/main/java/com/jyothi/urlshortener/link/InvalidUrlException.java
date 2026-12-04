package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The submitted long URL is not acceptable. Rendered as 400. */
public class InvalidUrlException extends ErrorResponseException {

    public InvalidUrlException(String detail) {
        super(HttpStatus.BAD_REQUEST, problem(detail), null);
    }

    private static ProblemDetail problem(String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Invalid URL");
        return problem;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
