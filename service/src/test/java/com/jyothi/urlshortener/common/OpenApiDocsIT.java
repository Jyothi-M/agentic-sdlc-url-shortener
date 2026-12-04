package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyothi.urlshortener.IntegrationTestBase;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** The generated OpenAPI document describes every endpoint, including its error responses. */
@AutoConfigureMockMvc
class OpenApiDocsIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    private JsonNode spec;

    @BeforeEach
    void loadSpec() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Files.writeString(Path.of("target", "openapi.json"), body); // handy for inspection
        spec = json.readTree(body);
    }

    @Test
    void hasTitleVersionAndDescription() {
        assertThat(spec.at("/info/title").asText()).isEqualTo("URL Shortener API");
        assertThat(spec.at("/info/version").asText()).isEqualTo("v1");
        assertThat(spec.at("/info/description").asText()).contains("302").contains("rate-limited");
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "/api/v1/links,                     post, 201, application/json",
            "/api/v1/links,                     post, 400, application/problem+json",
            "/api/v1/links,                     post, 429, application/problem+json",
            "/api/v1/links,                     post, 503, application/problem+json",
            "/api/v1/links/{shortCode},         get,  200, application/json",
            "/api/v1/links/{shortCode},         get,  404, application/problem+json",
            "/api/v1/links/{shortCode}/stats,   get,  200, application/json",
            "/api/v1/links/{shortCode}/stats,   get,  404, application/problem+json",
            "/{shortCode},                      get,  404, application/problem+json",
            "/{shortCode},                      get,  410, application/problem+json"
    })
    void responseIsDocumentedWithExample(String path, String method, String status, String mediaType) {
        JsonNode response = response(path, method, status);
        assertThat(response.isMissingNode()).as("%s %s %s documented", method, path, status).isFalse();
        JsonNode examples = response.path("content").path(mediaType).path("examples");
        assertThat(examples.isEmpty()).as("%s %s %s has examples for %s", method, path, status, mediaType).isFalse();
    }

    @Test
    void redirectDocuments302WithLocationAndNoStore() {
        JsonNode found = response("/{shortCode}", "get", "302");
        assertThat(found.path("headers").has("Location")).isTrue();
        assertThat(found.path("headers").has("Cache-Control")).isTrue();
    }

    @Test
    void redirectDocuments410WithNoStore() {
        JsonNode gone = response("/{shortCode}", "get", "410");
        assertThat(gone.path("headers").has("Cache-Control")).isTrue();
        assertThat(gone.path("headers").has("Location")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"CreateLinkRequest", "LinkResponse", "ClickStatsResponse"})
    void schemasDescribeExpiresAt(String schema) {
        JsonNode expiresAt = spec.path("components").path("schemas").path(schema).path("properties").path("expiresAt");
        assertThat(expiresAt.isMissingNode()).as("%s.expiresAt documented", schema).isFalse();
        assertThat(expiresAt.path("format").asText()).isEqualTo("date-time");
    }

    @ParameterizedTest
    @CsvSource({"LinkResponse", "ClickStatsResponse"})
    void responseSchemasDescribeExpiredFlag(String schema) {
        JsonNode expired = spec.path("components").path("schemas").path(schema).path("properties").path("expired");
        assertThat(expired.path("type").asText()).isEqualTo("boolean");
    }

    @Test
    void createDocumentsInvalidExpiryExample() {
        assertThat(response("/api/v1/links", "post", "400")
                .at("/content/application~1problem+json/examples").has("invalidExpiry")).isTrue();
    }

    @Test
    void createDocumentsRequestExampleAndRateLimitHeaders() {
        JsonNode post = spec.path("paths").path("/api/v1/links").path("post");
        assertThat(post.at("/requestBody/content/application~1json/examples").isEmpty()).isFalse();
        assertThat(post.at("/responses/201/headers").has("X-RateLimit-Remaining")).isTrue();
        assertThat(post.at("/responses/429/headers").has("Retry-After")).isTrue();
    }

    @Test
    void readEndpointsAreNotDocumentedAsRateLimited() {
        assertThat(response("/{shortCode}", "get", "429").isMissingNode()).isTrue();
        assertThat(response("/api/v1/links/{shortCode}/stats", "get", "429").isMissingNode()).isTrue();
    }

    private JsonNode response(String path, String method, String status) {
        return spec.path("paths").path(path).path(method).path("responses").path(status);
    }
}
