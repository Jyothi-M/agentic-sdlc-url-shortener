package com.jyothi.urlshortener.link;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** No link exists for the requested short code. Rendered as 404. */
public class LinkNotFoundException extends ErrorResponseException {

    public LinkNotFoundException(String shortCode) {
        super(HttpStatus.NOT_FOUND, problem(shortCode), null);
    }

    private static ProblemDetail problem(String shortCode) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND, "No link found for short code '" + shortCode + "'.");
        problem.setTitle("Link not found");
        return problem;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
