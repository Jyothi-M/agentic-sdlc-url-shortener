package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyothi.urlshortener.IntegrationTestBase;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Redirect lookups go through the Redis cache (cache-aside) against real Redis and Postgres. */
@AutoConfigureMockMvc
class RedirectCacheIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository links;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    ObjectMapper json;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    private Statistics hibernateStats;

    @BeforeEach
    void enableHibernateStatistics() {
        hibernateStats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        hibernateStats.setStatisticsEnabled(true);
        hibernateStats.clear();
    }

    @Test
    void secondRedirectIsServedFromCacheWithoutQueryingTheDatabase() throws Exception {
        Link link = newLink();
        hibernateStats.clear();

        redirect(link.getShortCode()).andExpect(header().string("Location", link.getLongUrl()));
        assertThat(hibernateStats.getQueryExecutionCount()).as("first redirect loads from Postgres").isEqualTo(1);

        redirect(link.getShortCode()).andExpect(header().string("Location", link.getLongUrl()));
        assertThat(hibernateStats.getQueryExecutionCount()).as("second redirect hits Redis only").isEqualTo(1);
    }

    @Test
    void cacheEntryIsJsonOfTheSmallRecordUnderLinkPrefixWithTtl() throws Exception {
        Link link = newLink();
        String key = LinkCacheConfig.KEY_PREFIX + link.getShortCode();
        assertThat(redis.hasKey(key)).isFalse();

        redirect(link.getShortCode());

        JsonNode cached = json.readTree(redis.opsForValue().get(key));
        assertThat(cached.get("id").asLong()).isEqualTo(link.getId());
        assertThat(cached.get("shortCode").asText()).isEqualTo(link.getShortCode());
        assertThat(cached.get("longUrl").asText()).isEqualTo(link.getLongUrl());
        assertThat(cached.get("expiresAt").isNull()).isTrue();
        assertThat(cached.size()).as("only id, shortCode, longUrl, expiresAt; no entity or type metadata")
                .isEqualTo(4);

        Long ttlSeconds = redis.getExpire(key, TimeUnit.SECONDS);
        assertThat(ttlSeconds).isPositive().isLessThanOrEqualTo(Duration.ofHours(24).toSeconds());
    }

    @Test
    void unknownCodeIsNotCached() throws Exception {
        String code = "Unknown" + UUID.randomUUID().toString().substring(0, 6).replace("-", "");

        mvc.perform(get("/{code}", code)).andExpect(status().isNotFound());
        mvc.perform(get("/{code}", code)).andExpect(status().isNotFound());

        assertThat(redis.hasKey(LinkCacheConfig.KEY_PREFIX + code)).isFalse();
        assertThat(hibernateStats.getQueryExecutionCount()).as("each miss goes to Postgres").isEqualTo(2);
    }

    @Test
    void codeCreatedAfterAMissResolves() throws Exception {
        String code = "Later" + UUID.randomUUID().toString().substring(0, 6).replace("-", "");
        mvc.perform(get("/{code}", code)).andExpect(status().isNotFound());

        links.saveAndFlush(new Link(code, "https://example.com/later", Instant.now()));

        redirect(code).andExpect(header().string("Location", "https://example.com/later"));
    }

    @Test
    void healthShowsDatabaseAndRedisAsSeparateComponents() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis.status").value("UP"));
        mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis").doesNotExist());
    }

    private Link newLink() {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return links.saveAndFlush(new Link(code, "https://example.com/" + code, Instant.now()));
    }

    private org.springframework.test.web.servlet.ResultActions redirect(String code) throws Exception {
        return mvc.perform(get("/{code}", code)).andExpect(status().isFound());
    }
}
