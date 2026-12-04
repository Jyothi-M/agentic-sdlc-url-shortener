package com.jyothi.urlshortener.link;

/** Example payloads for the OpenAPI docs. Constants, so annotations can use them. */
public final class LinkApiExamples {

    public static final String SHORT_CODE = "Ab3dE9x";

    public static final String CREATE_REQUEST = """
            {"url": "https://example.com/some/very/long/path?with=query", "expiresAt": "2027-01-01T00:00:00Z"}""";

    public static final String LINK = """
            {
              "shortCode": "Ab3dE9x",
              "shortUrl": "http://localhost:8080/Ab3dE9x",
              "longUrl": "https://example.com/some/very/long/path?with=query",
              "createdAt": "2026-12-03T10:15:30Z",
              "expiresAt": "2027-01-01T00:00:00Z",
              "expired": false
            }""";

    public static final String INVALID_EXPIRY = """
            {
              "type": "about:blank",
              "title": "Invalid expiry",
              "status": 400,
              "detail": "expiresAt must be in the future.",
              "instance": "/api/v1/links"
            }""";

    public static final String EXPIRED = """
            {
              "type": "about:blank",
              "title": "Link expired",
              "status": 410,
              "detail": "Link 'Ab3dE9x' expired at 2027-01-01T00:00:00Z.",
              "instance": "/Ab3dE9x"
            }""";

    public static final String INVALID_URL = """
            {
              "type": "about:blank",
              "title": "Invalid URL",
              "status": 400,
              "detail": "URL must be absolute and use http or https.",
              "instance": "/api/v1/links"
            }""";

    public static final String VALIDATION_FAILED = """
            {
              "type": "about:blank",
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed.",
              "instance": "/api/v1/links",
              "errors": {"url": "must not be blank"}
            }""";

    public static final String NOT_FOUND = """
            {
              "type": "about:blank",
              "title": "Link not found",
              "status": 404,
              "detail": "No link found for short code 'Ab3dE9x'.",
              "instance": "/Ab3dE9x"
            }""";

    public static final String CODE_UNAVAILABLE = """
            {
              "type": "about:blank",
              "title": "Short code unavailable",
              "status": 503,
              "detail": "Could not allocate a unique short code. Please retry.",
              "instance": "/api/v1/links"
            }""";

    private LinkApiExamples() {
    }
}
