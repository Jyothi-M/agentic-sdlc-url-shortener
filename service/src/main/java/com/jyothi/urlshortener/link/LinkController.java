package com.jyothi.urlshortener.link;

import com.jyothi.urlshortener.common.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** JSON API for managing short links. */
@Tag(name = "Links", description = "Create and inspect short links")
@RestController
@RequestMapping("/api/v1/links")
class LinkController {

    private final LinkService linkService;
    private final AppProperties appProperties;
    private final QrCodeGenerator qrCodeGenerator;

    LinkController(LinkService linkService, AppProperties appProperties, QrCodeGenerator qrCodeGenerator) {
        this.linkService = linkService;
        this.appProperties = appProperties;
        this.qrCodeGenerator = qrCodeGenerator;
    }

    @Operation(summary = "Create a short link",
            description = "Always creates a new 7-character short code, even for a URL shortened before. "
                    + "The URL must be absolute http(s), at most 2048 characters, and must not point at this service.")
    @ApiResponse(responseCode = "201", description = "Link created",
            headers = @Header(name = "Location", description = "URL of the new link's details",
                    schema = @Schema(type = "string", example = "http://localhost:8080/api/v1/links/Ab3dE9x")),
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = LinkResponse.class),
                    examples = @ExampleObject(name = "created", value = LinkApiExamples.LINK)))
    @ApiResponse(responseCode = "400", description = "Invalid URL or request body",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "invalidUrl", value = LinkApiExamples.INVALID_URL),
                            @ExampleObject(name = "validationFailed", value = LinkApiExamples.VALIDATION_FAILED)
                    }))
    @ApiResponse(responseCode = "503", description = "No unique short code found after 3 attempts; safe to retry",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "codeUnavailable", value = LinkApiExamples.CODE_UNAVAILABLE)))
    @PostMapping
    ResponseEntity<LinkResponse> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    examples = @ExampleObject(name = "create", value = LinkApiExamples.CREATE_REQUEST)))
            @Valid @RequestBody CreateLinkRequest request) {
        Link link = linkService.create(request.url());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{shortCode}")
                .buildAndExpand(link.getShortCode())
                .toUri();
        return ResponseEntity.created(location).body(LinkResponse.from(link, appProperties.baseUrl()));
    }

    @Operation(summary = "Get a short link's details", description = "Read from the database; never cached.")
    @ApiResponse(responseCode = "200", description = "The link",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = LinkResponse.class),
                    examples = @ExampleObject(name = "link", value = LinkApiExamples.LINK)))
    @ApiResponse(responseCode = "404", description = "No link with this short code",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "notFound", value = LinkApiExamples.NOT_FOUND)))
    @GetMapping("/{shortCode}")
    LinkResponse get(@Parameter(description = "Short code (case-sensitive)", example = LinkApiExamples.SHORT_CODE)
                     @PathVariable String shortCode) {
        return LinkResponse.from(linkService.getByShortCode(shortCode), appProperties.baseUrl());
    }

    // No `produces = image/png`: it would stop 400/404 ProblemDetail responses from being rendered.
    // Range checks use Spring's built-in method validation (HandlerMethodValidationException); do not add
    // @Validated to this class, or violations become ConstraintViolationException and a 500.
    @Operation(summary = "Get a QR code for a short link",
            description = "Returns a square PNG QR code that encodes the link's short URL. "
                    + "Read from the database; never cached, not rate limited, and not counted as a click.")
    @ApiResponse(responseCode = "200", description = "PNG image, exactly size x size pixels",
            content = @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "size is not an integer from 64 to 1024",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "invalidSize", value = LinkApiExamples.QR_INVALID_SIZE),
                            @ExampleObject(name = "typeMismatch", value = LinkApiExamples.QR_SIZE_NOT_A_NUMBER)
                    }))
    @ApiResponse(responseCode = "404", description = "No link with this short code",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "notFound", value = LinkApiExamples.NOT_FOUND)))
    @GetMapping("/{shortCode}/qr")
    ResponseEntity<byte[]> qr(
            @Parameter(description = "Short code (case-sensitive)", example = LinkApiExamples.SHORT_CODE)
            @PathVariable String shortCode,
            @Parameter(description = "Width and height of the image in pixels",
                    schema = @Schema(type = "integer", format = "int32",
                            minimum = "64", maximum = "1024", defaultValue = "256"))
            @RequestParam(defaultValue = "256") @Min(64) @Max(1024) int size) {
        Link link = linkService.getByShortCode(shortCode);
        byte[] png = qrCodeGenerator.png(ShortUrls.of(appProperties.baseUrl(), link.getShortCode()), size);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(png);
    }
}
