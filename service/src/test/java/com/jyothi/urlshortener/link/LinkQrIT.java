package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyothi.urlshortener.IntegrationTestBase;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/** GET /api/v1/links/{shortCode}/qr end to end against real Postgres. */
@AutoConfigureMockMvc
class LinkQrIT extends IntegrationTestBase {

    private static final String QR = "/api/v1/links/{code}/qr";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    LinkRepository links;

    @Test
    void returnsPngEncodingTheShortUrlAtDefaultSize() throws Exception {
        Link link = newLink();

        MockHttpServletResponse response = mvc.perform(get(QR, link.getShortCode()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse();

        byte[] png = response.getContentAsByteArray();
        assertThat(Arrays.copyOf(png, QrCodes.PNG_SIGNATURE.length)).isEqualTo(QrCodes.PNG_SIGNATURE);
        BufferedImage image = QrCodes.read(png);
        assertThat(image.getWidth()).isEqualTo(256);
        assertThat(image.getHeight()).isEqualTo(256);
        assertThat(QrCodes.decode(image)).isEqualTo(shortUrlOf(link)).isEqualTo("http://localhost:8080/" + link.getShortCode());
    }

    @ParameterizedTest(name = "size={0}")
    @ValueSource(ints = {64, 512, 1024})
    void customSizeGivesExactImageThatStillDecodes(int size) throws Exception {
        Link link = newLink();

        byte[] png = mvc.perform(get(QR, link.getShortCode()).param("size", Integer.toString(size)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();

        BufferedImage image = QrCodes.read(png);
        assertThat(image.getWidth()).isEqualTo(size);
        assertThat(image.getHeight()).isEqualTo(size);
        assertThat(QrCodes.decode(image)).isEqualTo(shortUrlOf(link));
    }

    @ParameterizedTest(name = "size={0}")
    @ValueSource(strings = {"63", "0", "-1"})
    void sizeBelowMinimumIs400Problem(String size) throws Exception {
        mvc.perform(get(QR, newLink().getShortCode()).param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Request validation failed."))
                .andExpect(jsonPath("$.errors.size").value("must be greater than or equal to 64"));
    }

    @ParameterizedTest(name = "size={0}")
    @ValueSource(strings = {"1025", "2000"})
    void sizeAboveMaximumIs400Problem(String size) throws Exception {
        mvc.perform(get(QR, newLink().getShortCode()).param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Request validation failed."))
                .andExpect(jsonPath("$.errors.size").value("must be less than or equal to 1024"));
    }

    @ParameterizedTest(name = "size={0}")
    @ValueSource(strings = {"abc", "12.5", "256px"})
    void nonIntegerSizeIs400Problem(String size) throws Exception {
        mvc.perform(get(QR, newLink().getShortCode()).param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void invalidSizeUnderPngAcceptStillReturnsProblem() throws Exception {
        mvc.perform(get(QR, newLink().getShortCode()).param("size", "2000").accept(MediaType.IMAGE_PNG))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.size").isNotEmpty());
    }

    @Test
    void unknownCodeIs404Problem() throws Exception {
        mvc.perform(get(QR, "nope404"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Link not found"))
                .andExpect(jsonPath("$.detail").value("No link found for short code 'nope404'."));
    }

    @Test
    void unknownCodeUnderPngAcceptStillReturnsProblem() throws Exception {
        mvc.perform(get(QR, "nope404").accept(MediaType.IMAGE_PNG))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Link not found"));
    }

    @Test
    void unknownCodeWithInvalidSizeIsStill4xxProblem() throws Exception {
        mvc.perform(get(QR, "nope404").param("size", "10"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void shortCodesAreCaseSensitive() throws Exception {
        String code = "Qr" + UUID.randomUUID().toString().replace("-", "").substring(0, 5).toLowerCase();
        links.saveAndFlush(new Link(code, "https://example.com/case", Instant.now()));
        String swapped = code.substring(0, 2).toLowerCase() + code.substring(2).toUpperCase();

        mvc.perform(get(QR, code)).andExpect(status().isOk());
        mvc.perform(get(QR, swapped))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No link found for short code '" + swapped + "'."));
    }

    @Test
    void qrRequestIsNotCountedAsClick() throws Exception {
        Link link = newLink();

        mvc.perform(get(QR, link.getShortCode())).andExpect(status().isOk());
        mvc.perform(get(QR, link.getShortCode()).param("size", "64")).andExpect(status().isOk());
        // One real redirect: once it lands, the count must stay at exactly 1. A click from the QR
        // requests, had one been published, would have been saved by then too.
        mvc.perform(get("/{code}", link.getShortCode())).andExpect(status().isFound());

        await().atMost(Duration.ofSeconds(10)).until(() -> totalClicks(link) == 1);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).until(() -> totalClicks(link) == 1);
    }

    @Test
    void isNotRateLimited() throws Exception {
        Link link = newLink();

        for (int i = 0; i < 30; i++) {
            mvc.perform(get(QR, link.getShortCode()).param("size", "64"))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("X-RateLimit-Remaining"))
                    .andExpect(header().doesNotExist("Retry-After"));
        }
    }

    @Test
    void existingLinkDetailsAreUnchanged() throws Exception {
        Link link = newLink();

        mvc.perform(get(QR, link.getShortCode())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/links/{code}", link.getShortCode()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.shortCode").value(link.getShortCode()))
                .andExpect(jsonPath("$.longUrl").value(link.getLongUrl()));
    }

    private Link newLink() {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return links.saveAndFlush(new Link(code, "https://example.com/" + code, Instant.now()));
    }

    private String shortUrlOf(Link link) throws Exception {
        String body = mvc.perform(get("/api/v1/links/{code}", link.getShortCode()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("shortUrl").asText();
    }

    private long totalClicks(Link link) throws Exception {
        String body = mvc.perform(get("/api/v1/links/{code}/stats", link.getShortCode()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("totalClicks").asLong();
    }
}
