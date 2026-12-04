package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyothi.urlshortener.IntegrationTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Creating links with a custom alias, end to end against real Postgres and Redis. */
@AutoConfigureMockMvc
class CustomAliasIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    LinkRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createWithAliasReturns201UsingAliasAsShortCode() throws Exception {
        String alias = unique("launch");
        String url = longUrl();

        create(url, alias)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/v1/links/" + alias))
                .andExpect(jsonPath("$.shortCode").value(alias))
                .andExpect(jsonPath("$.shortUrl").value("http://localhost:8080/" + alias))
                .andExpect(jsonPath("$.longUrl").value(url))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        assertThat(repository.findByShortCode(alias))
                .hasValueSatisfying(link -> assertThat(link.getLongUrl()).isEqualTo(url));
    }

    @Test
    void aliasCasePreservedInResponse() throws Exception {
        String alias = unique("MiXeD");

        create(longUrl(), alias)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value(alias));
    }

    @Test
    void redirectViaAliasReturns302WithNoStore() throws Exception {
        String alias = unique("go");
        String url = longUrl();
        create(url, alias).andExpect(status().isCreated());

        mvc.perform(get("/{code}", alias))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", url))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring-sale", "spring_sale", "a-b_c-d", "Mix_ed-1"})
    void aliasWithDashAndUnderscoreRedirects(String prefix) throws Exception {
        String alias = unique(prefix);
        String url = longUrl();
        create(url, alias).andExpect(status().isCreated());

        mvc.perform(get("/{code}", alias))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", url));
    }

    @Test
    void maxLengthAliasWorksEndToEnd() throws Exception {
        String alias = unique("x");
        alias = alias + "y".repeat(AliasValidator.MAX_LENGTH - alias.length());
        assertThat(alias).hasSize(32);
        String url = longUrl();

        create(url, alias).andExpect(status().isCreated());
        mvc.perform(get("/{code}", alias))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", url));
    }

    @Test
    void detailsForAliasReturn200() throws Exception {
        String alias = unique("info");
        String url = longUrl();
        create(url, alias).andExpect(status().isCreated());

        mvc.perform(get("/api/v1/links/{code}", alias))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(alias))
                .andExpect(jsonPath("$.shortUrl").value(endsWith("/" + alias)))
                .andExpect(jsonPath("$.longUrl").value(url));
    }

    @Test
    void redirectViaAliasRecordsClickInStats() throws Exception {
        String alias = unique("stats");
        create(longUrl(), alias).andExpect(status().isCreated());

        mvc.perform(get("/{code}", alias).with(r -> {
            r.setRemoteAddr("198.51.100.42");
            return r;
        })).andExpect(status().isFound());

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mvc.perform(get("/api/v1/links/{code}/stats", alias))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.shortCode").value(alias))
                        .andExpect(jsonPath("$.totalClicks").value(1))
                        .andExpect(jsonPath("$.uniqueVisitors").value(1)));
    }

    @Test
    void duplicateAliasReturns409AndKeepsOriginal() throws Exception {
        String alias = unique("dup");
        String original = longUrl();
        String other = longUrl();
        create(original, alias).andExpect(status().isCreated());

        create(other, alias)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Alias already in use"))
                .andExpect(jsonPath("$.detail").value("Alias '" + alias + "' is already in use."));

        assertThat(repository.findByShortCode(alias))
                .hasValueSatisfying(link -> assertThat(link.getLongUrl()).isEqualTo(original));
        assertThat(rowsWithLongUrl(other)).isZero();
        mvc.perform(get("/{code}", alias)).andExpect(header().string("Location", original));
    }

    @Test
    void duplicateAliasWithSameUrlStillReturns409() throws Exception {
        String alias = unique("same");
        String url = longUrl();
        create(url, alias).andExpect(status().isCreated());

        create(url, alias).andExpect(status().isConflict());
        assertThat(rowsWithLongUrl(url)).isEqualTo(1);
    }

    @Test
    void aliasEqualToExistingGeneratedCodeReturns409() throws Exception {
        String generatedUrl = longUrl();
        String code = shortCodeOf(create(generatedUrl, null));
        String other = longUrl();

        create(other, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Alias already in use"));

        assertThat(repository.findByShortCode(code))
                .hasValueSatisfying(link -> assertThat(link.getLongUrl()).isEqualTo(generatedUrl));
        assertThat(rowsWithLongUrl(other)).isZero();
    }

    @Test
    void aliasesAreCaseSensitive() throws Exception {
        String suffix = suffix();
        String upper = "Promo" + suffix;
        String lower = "promo" + suffix;
        String upperUrl = longUrl();
        String lowerUrl = longUrl();

        create(upperUrl, upper).andExpect(status().isCreated()).andExpect(jsonPath("$.shortCode").value(upper));
        create(lowerUrl, lower).andExpect(status().isCreated()).andExpect(jsonPath("$.shortCode").value(lower));

        mvc.perform(get("/{code}", upper)).andExpect(status().isFound()).andExpect(header().string("Location", upperUrl));
        mvc.perform(get("/{code}", lower)).andExpect(status().isFound()).andExpect(header().string("Location", lowerUrl));
        mvc.perform(get("/{code}", "PROMO" + suffix)).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ab", "a.b", "a/b", "a b", "-abc", "abc_", "café", "a%20b",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", // 33 chars
            "", "  ",
            "admin", "API", "Swagger-UI", "actuator", "health", "Error", "swagger"
    })
    void invalidAliasReturns400ProblemAndCreatesNothing(String alias) throws Exception {
        String url = longUrl();

        create(url, alias)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid alias"))
                .andExpect(jsonPath("$.detail").isNotEmpty());

        assertThat(rowsWithLongUrl(url)).isZero();
    }

    @Test
    void reservedAliasDetailNamesTheAlias() throws Exception {
        create(longUrl(), "ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Alias 'ADMIN' is reserved."));
    }

    @Test
    void blankAliasIsRejectedNotTreatedAsAbsent() throws Exception {
        create(longUrl(), "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Alias must not be blank."));
    }

    @Test
    void invalidUrlWithValidAliasReturns400AndLeavesAliasFree() throws Exception {
        String alias = unique("free");

        create("ftp://example.com/file", alias)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Invalid URL"));
        create("http://localhost:8080/abc1234", alias)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("URL must not point to this service."));
        assertThat(repository.findByShortCode(alias)).isEmpty();

        create(longUrl(), alias).andExpect(status().isCreated());
    }

    @Test
    void blankUrlWithAliasReturnsFieldError() throws Exception {
        create("", unique("blankurl"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.url").isNotEmpty());
    }

    @Test
    void nullAliasGeneratesRandomCode() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + longUrl() + "\",\"alias\":null}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value(matchesPattern("[0-9A-Za-z]{7}")));
    }

    @Test
    void omittedAliasGeneratesRandomCode() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + longUrl() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value(matchesPattern("[0-9A-Za-z]{7}")));
    }

    @Test
    void lookupBeforeCreationDoesNotPoisonCache() throws Exception {
        String alias = unique("later");
        String url = longUrl();

        mvc.perform(get("/{code}", alias)).andExpect(status().isNotFound());
        create(url, alias).andExpect(status().isCreated());

        mvc.perform(get("/{code}", alias))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", url));
    }

    @Test
    void concurrentCreatesOfSameAliasGiveOne201AndOne409() throws Exception {
        String alias = unique("race");
        int threads = 2;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String url = longUrl();
                Callable<Integer> task = () -> {
                    start.await();
                    return create(url, alias).andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(task));
            }
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM url_mapping WHERE short_code = ?", Integer.class, alias);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void widenedRouteDoesNotShadowOtherEndpoints() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", endsWith("/swagger-ui/index.html")));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/links/{code}", unique("unknown")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Link not found"));
    }

    @Test
    void unknownAliasWithDashReturns404Problem() throws Exception {
        mvc.perform(get("/{code}", unique("no-such_link")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    private ResultActions create(String url, String alias) throws Exception {
        String body = json.writeValueAsString(new CreateLinkRequest(url, alias));
        return mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String shortCodeOf(ResultActions result) throws Exception {
        JsonNode node = json.readTree(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        return node.get("shortCode").asText();
    }

    private int rowsWithLongUrl(String url) {
        Integer rows = jdbc.queryForObject("SELECT count(*) FROM url_mapping WHERE long_url = ?", Integer.class, url);
        return rows == null ? 0 : rows;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static String unique(String prefix) {
        return prefix + "-" + suffix();
    }

    private static String longUrl() {
        return "https://example.com/alias/" + UUID.randomUUID();
    }
}
