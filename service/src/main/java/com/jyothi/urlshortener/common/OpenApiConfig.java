package com.jyothi.urlshortener.common;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI metadata, plus the rate-limit responses that {@link RateLimitInterceptor} adds to link
 * creation. They are documented here, not in {@code link/}, because {@code link/} doesn't know
 * it is rate-limited.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    static final String PROBLEM_JSON = "application/problem+json";

    @Bean
    OpenAPI urlShortenerOpenApi() {
        return new OpenAPI().info(new Info()
                .title("URL Shortener API")
                .version("v1")
                .description("""
                        Create short links, redirect them, and see click statistics.

                        * Redirects use **302** with `Cache-Control: no-store`, so every click is counted.
                        * Errors are RFC 7807 problem details (`application/problem+json`).
                        * Link creation is rate-limited per client IP (`429` with `Retry-After`).
                        * No authentication in this version."""));
    }

    @Bean
    OpenApiCustomizer rateLimitResponses() {
        return openApi -> {
            PathItem path = openApi.getPaths() == null ? null : openApi.getPaths().get(WebConfig.CREATE_LINKS_PATH);
            Operation create = path == null ? null : path.getPost();
            if (create == null) {
                return;
            }
            ApiResponse created = create.getResponses().get("201");
            if (created != null) {
                created.addHeaderObject(RateLimitInterceptor.REMAINING_HEADER, new Header()
                        .description("Link creations left for this client before it is rate-limited")
                        .schema(new IntegerSchema()));
            }
            create.getResponses().addApiResponse("429", new ApiResponse()
                    .description("Too many links created from this client IP")
                    .addHeaderObject("Retry-After", new Header()
                            .description("Seconds until the next request is allowed")
                            .schema(new IntegerSchema()))
                    .content(new Content().addMediaType(PROBLEM_JSON, new MediaType()
                            .schema(new Schema<>().$ref("#/components/schemas/ProblemDetail"))
                            .addExamples("rateLimited", new Example().value(rateLimitedExample())))));
        };
    }

    private static Map<String, Object> rateLimitedExample() {
        Map<String, Object> example = new LinkedHashMap<>();
        example.put("type", "about:blank");
        example.put("title", "Too Many Requests");
        example.put("status", 429);
        example.put("detail", "Too many links created from this address. Retry after 3 seconds.");
        example.put("instance", WebConfig.CREATE_LINKS_PATH);
        return example;
    }
}
