package com.jyothi.urlshortener.link;

import java.time.Instant;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The link exists but has expired. Rendered as 410 with {@code Cache-Control: no-store}, so neither
 * browsers nor proxies remember the answer (like redirects).
 */
public class LinkExpiredException extends ErrorResponseException {

    public LinkExpiredException(String shortCode, Instant expiresAt) {
        super(HttpStatus.GONE, problem(shortCode, expiresAt), null);
        getHeaders().setCacheControl(CacheControl.noStore().getHeaderValue());
    }

    private static ProblemDetail problem(String shortCode, Instant expiresAt) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.GONE, "Link '" + shortCode + "' expired at " + expiresAt + ".");
        problem.setTitle("Link expired");
        return problem;
    }

    @Override
    public String getMessage() {
        return getBody().getDetail();
    }
}
