package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The requested custom alias is already used as a short code. Rendered as 409; never retried. */
public class AliasTakenException extends ErrorResponseException {

    private final String alias;

    public AliasTakenException(String alias) {
        super(HttpStatus.CONFLICT, problem(alias), null);
        this.alias = alias;
    }

    private static ProblemDetail problem(String alias) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "Alias '" + alias + "' is already in use.");
        problem.setTitle("Alias already in use");
        return problem;
    }

    public String getAlias() {
        return alias;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
