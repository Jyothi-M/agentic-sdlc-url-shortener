package com.jyothi.urlshortener.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jyothi.urlshortener.IntegrationTestBase;
import com.jyothi.urlshortener.common.IpHasher;
import com.jyothi.urlshortener.link.Link;
import com.jyothi.urlshortener.link.LinkRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Redirect → async click recording → stats, end to end against real Postgres. */
@AutoConfigureMockMvc
class ClickAnalyticsIT extends IntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository links;

    @Autowired
    ClickEventRepository clicks;

    @Autowired
    IpHasher ipHasher;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void redirectRecordsClickWithHashedIpAndHeaders() throws Exception {
        Link link = newLink();

        redirect(link, "198.51.100.23", "TestAgent/1.0", "https://ref.example/page");

        ClickEvent click = awaitClicks(link, 1).get(0);
        assertThat(click.getIpHash()).isEqualTo(ipHasher.hash("198.51.100.23"));
        assertThat(click.getUserAgent()).isEqualTo("TestAgent/1.0");
        assertThat(click.getReferrer()).isEqualTo("https://ref.example/page");
        assertThat(click.getClickedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    void headRedirectsButRecordsNoClick() throws Exception {
        Link link = newLink();

        mvc.perform(head("/{code}", link.getShortCode()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", link.getLongUrl()))
                .andExpect(header().string("Cache-Control", "no-store"));
        // A GET afterwards is recorded. Once it lands, the count must stay at exactly 1: a click
        // from the HEAD, had one been published, would have been saved by then too.
        redirect(link, "198.51.100.5", null, null);

        await().atMost(WAIT).until(() -> clicks.countByLinkId(link.getId()) == 1);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> clicks.countByLinkId(link.getId()) == 1);
    }

    @Test
    void rawIpNeverReachesTheDatabase() throws Exception {
        String rawIp = "198.51.100.77";
        Link link = newLink();

        redirect(link, rawIp, "TestAgent/1.0", null);
        awaitClicks(link, 1);

        // Scan every column of every row, in both tables, as text.
        Integer matches = jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM click_event c WHERE c::text LIKE ?)
                     + (SELECT count(*) FROM url_mapping u WHERE u::text LIKE ?)
                """, Integer.class, "%" + rawIp + "%", "%" + rawIp + "%");
        assertThat(matches).isZero();
    }

    @Test
    void longHeadersAreTruncatedNotRejected() throws Exception {
        Link link = newLink();

        redirect(link, "198.51.100.1", "u".repeat(1000), "https://ref.example/" + "r".repeat(3000));

        ClickEvent click = awaitClicks(link, 1).get(0);
        assertThat(click.getUserAgent()).hasSize(ClickEvent.USER_AGENT_MAX_LENGTH);
        assertThat(click.getReferrer()).hasSize(ClickEvent.REFERRER_MAX_LENGTH);
    }

    @Test
    void statsCountTotalUniqueAndPerDayFromRedirects() throws Exception {
        Link link = newLink();

        redirect(link, "198.51.100.1", null, null);
        redirect(link, "198.51.100.1", null, null);
        redirect(link, "198.51.100.2", null, null);
        awaitClicks(link, 3);

        mvc.perform(get("/api/v1/links/{code}/stats", link.getShortCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(link.getShortCode()))
                .andExpect(jsonPath("$.totalClicks").value(3))
                .andExpect(jsonPath("$.uniqueVisitors").value(2))
                .andExpect(jsonPath("$.clicksPerDay[0].date").value(LocalDate.now(ZoneOffset.UTC).toString()))
                .andExpect(jsonPath("$.clicksPerDay[0].clicks").value(3))
                .andExpect(jsonPath("$.expiresAt").value(nullValue()))
                .andExpect(jsonPath("$.expired").value(false));
    }

    @Test
    void expiredLinkRecordsNoClickAndStatsStillWork() throws Exception {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Instant expiresAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);
        Link link = links.saveAndFlush(
                new Link(code, "https://example.com/" + code, expiresAt.minusSeconds(3600), expiresAt));

        mvc.perform(get("/{code}", code).with(r -> {
                    r.setRemoteAddr("198.51.100.9");
                    return r;
                }))
                .andExpect(status().isGone());
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .until(() -> clicks.countByLinkId(link.getId()) == 0);

        mvc.perform(get("/api/v1/links/{code}/stats", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(code))
                .andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.expired").value(true));
    }

    @Test
    void statsGroupByUtcDayOldestFirst() throws Exception {
        Link link = newLink();
        String hashA = ipHasher.hash("198.51.100.1");
        String hashB = ipHasher.hash("198.51.100.2");
        // 23:30 UTC and 00:30 UTC the next day: different UTC days.
        clicks.save(new ClickEvent(link.getId(), Instant.parse("2026-03-02T00:30:00Z"), hashA, null, null));
        clicks.save(new ClickEvent(link.getId(), Instant.parse("2026-03-01T23:30:00Z"), hashA, null, null));
        clicks.save(new ClickEvent(link.getId(), Instant.parse("2026-03-01T10:00:00Z"), hashB, null, null));
        clicks.save(new ClickEvent(link.getId(), Instant.parse("2026-03-01T11:00:00Z"), null, null, null));

        mvc.perform(get("/api/v1/links/{code}/stats", link.getShortCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks").value(4))
                .andExpect(jsonPath("$.uniqueVisitors").value(2))  // unknown IP not counted
                .andExpect(jsonPath("$.clicksPerDay.length()").value(2))
                .andExpect(jsonPath("$.clicksPerDay[0].date").value("2026-03-01"))
                .andExpect(jsonPath("$.clicksPerDay[0].clicks").value(3))
                .andExpect(jsonPath("$.clicksPerDay[1].date").value("2026-03-02"))
                .andExpect(jsonPath("$.clicksPerDay[1].clicks").value(1));
    }

    @Test
    void statsForLinkWithoutClicksAreZero() throws Exception {
        Link link = newLink();

        mvc.perform(get("/api/v1/links/{code}/stats", link.getShortCode()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.uniqueVisitors").value(0))
                .andExpect(jsonPath("$.clicksPerDay").isEmpty());
    }

    @Test
    void statsForUnknownCodeReturn404Problem() throws Exception {
        mvc.perform(get("/api/v1/links/{code}/stats", "nope404"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Link not found"));
    }

    private Link newLink() {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return links.saveAndFlush(new Link(code, "https://example.com/" + code, Instant.now()));
    }

    private void redirect(Link link, String ip, String userAgent, String referrer) throws Exception {
        MockHttpServletRequestBuilder request = get("/{code}", link.getShortCode())
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                });
        if (userAgent != null) {
            request.header("User-Agent", userAgent);
        }
        if (referrer != null) {
            request.header("Referer", referrer);
        }
        mvc.perform(request).andExpect(status().isFound());
    }

    private List<ClickEvent> awaitClicks(Link link, int expected) {
        await().atMost(WAIT).until(() -> clicks.countByLinkId(link.getId()) == expected);
        return clicks.findAll().stream().filter(c -> c.getLinkId().equals(link.getId())).toList();
    }
}
