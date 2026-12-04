package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyothi.urlshortener.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** End-to-end HTTP behaviour of the link endpoints against real Postgres. */
@AutoConfigureMockMvc
class LinkApiIT extends IntegrationTestBase {

    private static final String LONG_URL = "https://example.com/some/long/path?x=1";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    LinkRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createReturns201WithLinkAndLocation() throws Exception {
        create(LONG_URL)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesPattern("http://localhost/api/v1/links/[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.shortCode").value(matchesPattern("[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.shortUrl").value(matchesPattern("http://localhost:8080/[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.longUrl").value(LONG_URL))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
    }

    @Test
    void createPersistsLink() throws Exception {
        String code = shortCodeOf(create(LONG_URL));

        assertThat(repository.findByShortCode(code))
                .hasValueSatisfying(link -> assertThat(link.getLongUrl()).isEqualTo(LONG_URL));
    }

    @Test
    void sameUrlTwiceGetsDifferentCodes() throws Exception {
        String first = shortCodeOf(create(LONG_URL));
        String second = shortCodeOf(create(LONG_URL));

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void createRejectsNonHttpScheme() throws Exception {
        create("ftp://example.com/file")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid URL"))
                .andExpect(jsonPath("$.detail").value("URL must be absolute and use http or https."));
    }

    @Test
    void createRejectsSelfReferencingUrl() throws Exception {
        create("http://localhost:8080/abc1234")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("URL must not point to this service."));
    }

    @Test
    void createRejectsBlankUrlWithFieldError() throws Exception {
        create("")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.url").isNotEmpty());
    }

    @Test
    void createRejectsTooLongUrl() throws Exception {
        create("https://example.com/" + "a".repeat(2048))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.url").isNotEmpty());
    }

    @Test
    void createRejectsMalformedJson() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void getReturnsLinkDetails() throws Exception {
        String code = shortCodeOf(create(LONG_URL));

        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(code))
                .andExpect(jsonPath("$.shortUrl").value(endsWith("/" + code)))
                .andExpect(jsonPath("$.longUrl").value(LONG_URL));
    }

    @Test
    void getUnknownCodeReturns404Problem() throws Exception {
        mvc.perform(get("/api/v1/links/{code}", "nope404"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Link not found"));
    }

    @Test
    void redirectReturns302WithNoStore() throws Exception {
        String code = shortCodeOf(create(LONG_URL));

        mvc.perform(get("/{code}", code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", LONG_URL))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void redirectUnknownCodeReturns404Problem() throws Exception {
        mvc.perform(get("/{code}", "nope404"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shortCodesAreCaseSensitive() throws Exception {
        repository.saveAndFlush(new Link("CaseAb1", LONG_URL, Instant.now()));

        mvc.perform(get("/{code}", "CaseAb1")).andExpect(status().isFound());
        mvc.perform(get("/{code}", "cASEaB1")).andExpect(status().isNotFound());
    }

    @Test
    void swaggerUiIsNotTreatedAsShortCode() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", endsWith("/swagger-ui/index.html")));
    }

    // --- expiry ---

    @Test
    void createWithExpiryEchoesUtcInstantAndStoresIt() throws Exception {
        Instant expiresAt = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);
        // Sent with a +02:00 offset; returned and stored in UTC.
        String sent = expiresAt.atOffset(ZoneOffset.ofHours(2)).toString();

        String code = shortCodeOf(createJson("{\"url\":\"" + LONG_URL + "\",\"expiresAt\":\"" + sent + "\"}")
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(false)));

        assertThat(repository.findByShortCode(code))
                .hasValueSatisfying(link -> assertThat(link.getExpiresAt()).isEqualTo(expiresAt));
        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(false));
        mvc.perform(get("/{code}", code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", LONG_URL));
    }

    @Test
    void createWithoutExpiryNeverExpires() throws Exception {
        String code = shortCodeOf(createJson("{\"url\":\"" + LONG_URL + "\"}")
                .andExpect(jsonPath("$.expiresAt").value(nullValue()))
                .andExpect(jsonPath("$.expired").value(false)));

        assertThat(repository.findByShortCode(code))
                .hasValueSatisfying(link -> assertThat(link.getExpiresAt()).isNull());
        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(jsonPath("$.expiresAt").value(nullValue()))
                .andExpect(jsonPath("$.expired").value(false));
    }

    @Test
    void createWithExplicitNullExpiryIsSameAsOmitted() throws Exception {
        String code = shortCodeOf(createJson("{\"url\":\"" + LONG_URL + "\",\"expiresAt\":null}")
                .andExpect(jsonPath("$.expiresAt").value(nullValue()))
                .andExpect(jsonPath("$.expired").value(false)));

        assertThat(repository.findByShortCode(code))
                .hasValueSatisfying(link -> assertThat(link.getExpiresAt()).isNull());
    }

    @ParameterizedTest(name = "expiresAt={0}")
    @ValueSource(strings = {
            "\"2020-01-01T00:00:00Z\"",          // past
            "\"2999-01-01T00:00:00Z\"",          // beyond the 365-day horizon
            "\"2027-01-01T00:00:00\"",           // no offset
            "1798761600",                        // epoch number
            "\"not-a-date\"",                    // garbage
            "\"\""                               // empty
    })
    void createRejectsInvalidExpiryWithProblemAndCreatesNothing(String expiresAtJson) throws Exception {
        String url = "https://example.com/invalid-expiry/" + UUID.randomUUID();

        createJson("{\"url\":\"" + url + "\",\"expiresAt\":" + expiresAtJson + "}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid expiry"))
                .andExpect(jsonPath("$.detail").isNotEmpty());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM url_mapping WHERE long_url = ?", Integer.class, url))
                .isZero();
    }

    @Test
    void createRejectsNonStringExpiryAsBadRequest() throws Exception {
        String url = "https://example.com/invalid-expiry/" + UUID.randomUUID();

        createJson("{\"url\":\"" + url + "\",\"expiresAt\":{\"at\":1}}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM url_mapping WHERE long_url = ?", Integer.class, url))
                .isZero();
    }

    @Test
    void expiredLinkReturns410ButDetailsStill200() throws Exception {
        String code = "Exp" + UUID.randomUUID().toString().replace("-", "").substring(0, 9);
        Instant expiresAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);
        repository.saveAndFlush(new Link(code, LONG_URL, expiresAt.minusSeconds(3600), expiresAt));

        mvc.perform(get("/{code}", code))
                .andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Link expired"))
                .andExpect(jsonPath("$.detail").value("Link '" + code + "' expired at " + expiresAt + "."));
        mvc.perform(head("/{code}", code))
                .andExpect(status().isGone())
                .andExpect(header().doesNotExist("Location"));
        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(true));
    }

    @Test
    void legacyRowWithoutExpiryKeepsRedirecting() throws Exception {
        String code = "Old" + UUID.randomUUID().toString().replace("-", "").substring(0, 9);
        jdbc.update("INSERT INTO url_mapping (short_code, long_url, created_at, expires_at) VALUES (?, ?, now(), NULL)",
                code, LONG_URL);

        mvc.perform(get("/{code}", code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", LONG_URL));
    }

    private ResultActions createJson(String body) throws Exception {
        return mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions create(String url) throws Exception {
        String body = json.writeValueAsString(new CreateLinkRequest(url, null));
        return mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String shortCodeOf(ResultActions result) throws Exception {
        JsonNode node = json.readTree(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        return node.get("shortCode").asText();
    }
}
