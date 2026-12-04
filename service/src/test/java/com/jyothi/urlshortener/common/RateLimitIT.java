package com.jyothi.urlshortener.common;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jyothi.urlshortener.IntegrationTestBase;
import com.jyothi.urlshortener.link.Link;
import com.jyothi.urlshortener.link.LinkRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Rate limiting of link creation, with capacity 3 per IP (small-rate-limit profile). Each test
 * uses its own client IP, so tests don't share buckets.
 */
@AutoConfigureMockMvc
@ActiveProfiles("small-rate-limit")
class RateLimitIT extends IntegrationTestBase {

    private static final int CAPACITY = 3;

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository links;

    @Test
    void createIsLimitedPerIpWith429AndRetryAfter() throws Exception {
        String ip = "198.51.100.10";
        for (int remaining = CAPACITY - 1; remaining >= 0; remaining--) {
            create(ip)
                    .andExpect(status().isCreated())
                    .andExpect(header().string("X-RateLimit-Remaining", Integer.toString(remaining)));
        }

        create(ip)
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("Retry-After", matchesPattern("[1-9][0-9]*")))
                .andExpect(header().doesNotExist("X-RateLimit-Remaining"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"));
    }

    @Test
    void anotherIpIsNotAffected() throws Exception {
        exhaust("198.51.100.20");

        create("198.51.100.21")
                .andExpect(status().isCreated())
                .andExpect(header().string("X-RateLimit-Remaining", Integer.toString(CAPACITY - 1)));
    }

    @Test
    void redirectsAndReadsAreNeverLimited() throws Exception {
        String ip = "198.51.100.30";
        exhaust(ip);
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        links.saveAndFlush(new Link(code, "https://example.com/" + code, Instant.now()));

        for (int i = 0; i < CAPACITY * 3; i++) {
            mvc.perform(get("/{code}", code).with(fromIp(ip)))
                    .andExpect(status().isFound())
                    .andExpect(header().doesNotExist("X-RateLimit-Remaining"));
            mvc.perform(get("/api/v1/links/{code}", code).with(fromIp(ip))).andExpect(status().isOk());
            mvc.perform(get("/api/v1/links/{code}/stats", code).with(fromIp(ip))).andExpect(status().isOk());
        }
    }

    @Test
    void createWithAliasSharesTheSameLimit() throws Exception {
        String ip = "198.51.100.40";
        String prefix = "rl-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + "-";
        create(ip).andExpect(status().isCreated());
        createWithAlias(ip, prefix + "1").andExpect(status().isCreated());
        createWithAlias(ip, prefix + "2").andExpect(status().isCreated())
                .andExpect(header().string("X-RateLimit-Remaining", "0"));

        createWithAlias(ip, prefix + "3")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", matchesPattern("[1-9][0-9]*")));
        mvc.perform(get("/{code}", prefix + "3")).andExpect(status().isNotFound());
    }

    private ResultActions createWithAlias(String ip, String alias) throws Exception {
        return mvc.perform(post("/api/v1/links").with(fromIp(ip))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://example.com/rate-limited\",\"alias\":\"" + alias + "\"}"));
    }

    private void exhaust(String ip) throws Exception {
        for (int i = 0; i < CAPACITY; i++) {
            create(ip).andExpect(status().isCreated());
        }
        create(ip).andExpect(status().isTooManyRequests());
    }

    private ResultActions create(String ip) throws Exception {
        return mvc.perform(post("/api/v1/links").with(fromIp(ip))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://example.com/rate-limited\"}"));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor fromIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
