package com.jyothi.orchestrator.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** The API's error types: each becomes an RFC 7807 {@code ProblemDetail} with the given status and detail. */
public final class ApiErrors {

    private ApiErrors() {}

    public static class ApiException extends ErrorResponseException {
        protected ApiException(HttpStatus status, String title, String detail) {
            super(status, problem(status, title, detail), null);
        }

        private static ProblemDetail problem(HttpStatus status, String title, String detail) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
            problem.setTitle(title);
            return problem;
        }

        @Override
        public String getMessage() {
            return getBody().getDetail();
        }
    }

    public static class NotFoundException extends ApiException {
        public NotFoundException(String detail) {
            super(HttpStatus.NOT_FOUND, "Not found", detail);
        }
    }

    public static class ConflictException extends ApiException {
        public ConflictException(String detail) {
            super(HttpStatus.CONFLICT, "Conflict", detail);
        }
    }

    public static class BadRequestException extends ApiException {
        public BadRequestException(String detail) {
            super(HttpStatus.BAD_REQUEST, "Bad request", detail);
        }
    }

    public static class UnavailableException extends ApiException {
        public UnavailableException(String detail) {
            super(HttpStatus.SERVICE_UNAVAILABLE, "Service unavailable", detail);
        }
    }
}
