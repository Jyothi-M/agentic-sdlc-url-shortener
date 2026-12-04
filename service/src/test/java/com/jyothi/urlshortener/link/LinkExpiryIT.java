package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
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
import com.jyothi.urlshortener.MutableClock;
import com.jyothi.urlshortener.analytics.ClickEventRepository;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Link expiry end to end with a controllable clock: create-time validation, the inclusive boundary
 * ({@code now >= expiresAt}) on the redirect path for cached and uncached links, 410 responses,
 * click recording, the details/stats flags and the Redis cache entry.
 *
 * <p>Every test sets the clock itself; the clock bean is shared by the whole (own) context.
 */
@AutoConfigureMockMvc
@Import(LinkExpiryIT.MutableClockConfig.class)
class LinkExpiryIT extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TestConfiguration(proxyBeanMethods = false)
    static class MutableClockConfig {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    MutableClock clock;

    @Autowired
    Clock injectedClock;

    @Autowired
    LinkRepository links;

    @Autowired
    ClickEventRepository clicks;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    private Statistics hibernateStats;
    private Instant base;

    @BeforeEach
    void resetClockAndStatistics() {
        base = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.set(base);
        hibernateStats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        hibernateStats.setStatisticsEnabled(true);
        hibernateStats.clear();
    }

    @Test
    void applicationUsesTheMutableClock() {
        assertThat(injectedClock).isSameAs(clock);
    }

    // --- uncached link: boundary -1 ms / 0 / +1 ms ---

    @Test
    void uncachedLinkRedirectsOneMillisecondBeforeExpiry() throws Exception {
        Instant expiresAt = base.plus(Duration.ofDays(1));
        String code = createWithExpiry(expiresAt);
        assertThat(redis.hasKey(key(code))).as("not cached yet").isFalse();

        clock.set(expiresAt.minusMillis(1));

        assertRedirects(code);
    }

    @Test
    void uncachedLinkIsGoneExactlyAtExpiry() throws Exception {
        Instant expiresAt = base.plus(Duration.ofDays(1));
        String code = createWithExpiry(expiresAt);
        assertThat(redis.hasKey(key(code))).as("not cached yet").isFalse();

        clock.set(expiresAt);

        assertGone(mvc.perform(get("/{code}", code)), code, expiresAt);
    }

    @Test
    void uncachedLinkIsGoneOneMillisecondAfterExpiry() throws Exception {
        Instant expiresAt = base.plus(Duration.ofDays(1));
        String code = createWithExpiry(expiresAt);
        assertThat(redis.hasKey(key(code))).as("not cached yet").isFalse();

        clock.set(expiresAt.plusMillis(1));

        assertGone(mvc.perform(get("/{code}", code)), code, expiresAt);
    }

    // --- cached link: boundary -1 ms / 0 / +1 ms, then click count ---

    @Test
    void cachedLinkStopsRedirectingExactlyAtExpiryAndOnlyRedirectsAreCounted() throws Exception {
        Instant expiresAt = base.plus(Duration.ofDays(1));
        String code = createWithExpiry(expiresAt);
        Link link = links.findByShortCode(code).orElseThrow();

        clock.set(expiresAt.minus(Duration.ofHours(1)));
        assertRedirects(code);                                         // click 1, primes the cache
        assertThat(redis.hasKey(key(code))).as("cached after first redirect").isTrue();

        hibernateStats.clear();
        clock.set(expiresAt.minusMillis(1));
        assertRedirects(code);                                         // click 2
        assertThat(hibernateStats.getQueryExecutionCount()).as("served from Redis").isZero();

        clock.set(expiresAt);
        assertGone(mvc.perform(get("/{code}", code)), code, expiresAt);
        assertThat(hibernateStats.getQueryExecutionCount()).as("410 also decided from the cached entry").isZero();

        clock.set(expiresAt.plusMillis(1));
        assertGone(mvc.perform(get("/{code}", code)), code, expiresAt);

        assertThat(redis.hasKey(key(code)))
                .as("entry is still cached, so the re-check on hit is what blocks the redirect").isTrue();

        await().atMost(WAIT).until(() -> clicks.countByLinkId(link.getId()) == 2);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> clicks.countByLinkId(link.getId()) == 2);
    }

    @Test
    void headOnExpiredLinkIsGoneWithoutLocation() throws Exception {
        Instant expiresAt = base.plus(Duration.ofMinutes(5));
        String code = createWithExpiry(expiresAt);

        clock.set(expiresAt.minusMillis(1));
        mvc.perform(head("/{code}", code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", longUrl(code)));

        clock.set(expiresAt);
        mvc.perform(head("/{code}", code))
                .andExpect(status().isGone())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"));
    }

    @Test
    void expiredLinkRecordsNoClick() throws Exception {
        Instant expiresAt = base.plus(Duration.ofMinutes(5));
        String code = createWithExpiry(expiresAt);
        Link link = links.findByShortCode(code).orElseThrow();

        clock.set(expiresAt.plusSeconds(1));
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/{code}", code)).andExpect(status().isGone());
        }

        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> clicks.countByLinkId(link.getId()) == 0);
    }

    @Test
    void linkWithoutExpiryKeepsRedirectingForever() throws Exception {
        String code = create("{\"url\":\"" + longUrl("never") + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").isEmpty())
                .andExpect(jsonPath("$.expired").value(false))
                .andReturn().getResponse().getContentAsString().transform(this::shortCode);

        clock.set(base.plus(Duration.ofDays(3650)));

        mvc.perform(get("/{code}", code)).andExpect(status().isFound());
        mvc.perform(get("/api/v1/links/{code}", code)).andExpect(jsonPath("$.expired").value(false));
    }

    // --- details and stats ---

    @Test
    void detailsAndStatsReportExpiryOnBothSidesOfTheBoundary() throws Exception {
        Instant expiresAt = base.plus(Duration.ofDays(1));
        String code = createWithExpiry(expiresAt);

        clock.set(expiresAt.minusMillis(1));
        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(false));
        mvc.perform(get("/api/v1/links/{code}/stats", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(false));

        clock.set(expiresAt);
        mvc.perform(get("/api/v1/links/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(code))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(true));
        mvc.perform(get("/api/v1/links/{code}/stats", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(code))
                .andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(true));
    }

    // --- create-time validation against the injected clock ---

    @Test
    void createRejectsExpiryEqualToNow() throws Exception {
        assertInvalidExpiryAndNothingSaved(base.toString(), "expiresAt must be in the future.");
    }

    @Test
    void createRejectsExpiryInThePast() throws Exception {
        assertInvalidExpiryAndNothingSaved(base.minusMillis(1).toString(), "expiresAt must be in the future.");
    }

    @Test
    void createAcceptsExpiryExactlyAtMaxHorizon() throws Exception {
        Instant horizon = base.plus(Duration.ofDays(365));

        create(body(longUrl("horizon"), horizon.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").value(horizon.toString()))
                .andExpect(jsonPath("$.expired").value(false));
    }

    @Test
    void createRejectsExpiryOneMillisecondBeyondMaxHorizon() throws Exception {
        assertInvalidExpiryAndNothingSaved(base.plus(Duration.ofDays(365)).plusMillis(1).toString(),
                "expiresAt must be at most PT8760H in the future.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-01T00:00:00", "garbage", "2027-01-01"})
    void createRejectsMalformedExpiry(String raw) throws Exception {
        assertInvalidExpiryAndNothingSaved(raw,
                "expiresAt must be an ISO-8601 date-time with an offset, e.g. 2027-01-01T00:00:00Z.");
    }

    // --- Redis entry ---

    @Test
    void cacheEntryCarriesExpiryAndTtlIsCappedAtTimeUntilExpiry() throws Exception {
        Instant expiresAt = base.plus(Duration.ofMinutes(10));
        String code = createWithExpiry(expiresAt);

        assertRedirects(code);

        JsonNode cached = json.readTree(redis.opsForValue().get(key(code)));
        assertThat(Instant.parse(cached.get("expiresAt").asText())).isEqualTo(expiresAt);
        Long ttlSeconds = redis.getExpire(key(code), TimeUnit.SECONDS);
        assertThat(ttlSeconds).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(10).toSeconds());
    }

    @Test
    void legacyUnversionedCacheEntryIsIgnored() throws Exception {
        Instant expiresAt = base.plus(Duration.ofMinutes(10));
        String code = createWithExpiry(expiresAt);
        Link link = links.findByShortCode(code).orElseThrow();
        // The pre-expiry JSON shape, under the pre-expiry key: it would say "never expires".
        String legacyKey = "link:" + code;
        redis.opsForValue().set(legacyKey, "{\"id\":" + link.getId() + ",\"shortCode\":\"" + code
                + "\",\"longUrl\":\"" + longUrl(code) + "\"}", Duration.ofMinutes(5));
        try {
            clock.set(expiresAt);

            assertGone(mvc.perform(get("/{code}", code)), code, expiresAt);
        } finally {
            redis.delete(legacyKey);
        }
    }

    // --- helpers ---

    private String createWithExpiry(Instant expiresAt) throws Exception {
        String code = shortCode(create(body(longUrl(UUID.randomUUID().toString()), expiresAt.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(false))
                .andReturn().getResponse().getContentAsString());
        // Re-label the long URL with the code, so redirects can be checked without tracking it.
        jdbc.update("UPDATE url_mapping SET long_url = ? WHERE short_code = ?", longUrl(code), code);
        return code;
    }

    private void assertRedirects(String code) throws Exception {
        mvc.perform(get("/{code}", code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", longUrl(code)))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    private static void assertGone(ResultActions result, String code, Instant expiresAt) throws Exception {
        result.andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.title").value("Link expired"))
                .andExpect(jsonPath("$.detail").value("Link '" + code + "' expired at " + expiresAt + "."));
    }

    private void assertInvalidExpiryAndNothingSaved(String expiresAt, String detail) throws Exception {
        String url = longUrl(UUID.randomUUID().toString());
        create(body(url, expiresAt))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Invalid expiry"))
                .andExpect(jsonPath("$.detail").value(detail));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM url_mapping WHERE long_url = ?", Integer.class, url))
                .as("no link created").isZero();
    }

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String body(String url, String expiresAt) throws Exception {
        return json.writeValueAsString(new CreateLinkRequest(url, expiresAt));
    }

    private String shortCode(String responseBody) {
        try {
            return json.readTree(responseBody).get("shortCode").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String longUrl(String suffix) {
        return "https://example.com/expiry/" + suffix;
    }

    private static String key(String code) {
        return LinkCacheConfig.KEY_PREFIX + code;
    }
}
