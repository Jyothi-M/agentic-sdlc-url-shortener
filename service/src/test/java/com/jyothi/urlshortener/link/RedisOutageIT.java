package com.jyothi.urlshortener.link;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jyothi.urlshortener.IntegrationTestBase;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Pauses the shared Redis container (so commands time out, like a hung Redis) and checks that the
 * service degrades instead of failing. Pausing, unlike stopping, keeps the container's mapped port,
 * so Redis is fully usable again by later test classes once it is unpaused.
 *
 * <p>Docker calls have no timeout of their own, so a stalled daemon would otherwise hang the build
 * (once locally: 17 minutes). The class-level {@code @Timeout} covers the test methods only; JUnit
 * does not apply it to lifecycle methods, so the pause and unpause methods carry their own.
 */
@AutoConfigureMockMvc
@Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RedisOutageIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository links;

    private Link link;

    @BeforeEach
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void createLinkAndPauseRedis() {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        link = links.saveAndFlush(new Link(code, "https://example.com/" + code, Instant.now()));
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
    }

    @AfterEach
    @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void unpauseRedis() {
        REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
    }

    @Test
    void redirectStillWorksFromPostgres() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/{code}", link.getShortCode()))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", link.getLongUrl()));
        }
    }

    @Test
    void expiredLinkReturns410FromPostgresNot500() throws Exception {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Instant expiresAt = Instant.now().minusSeconds(60);
        links.saveAndFlush(new Link(code, "https://example.com/" + code, expiresAt.minusSeconds(3600), expiresAt));

        mvc.perform(get("/{code}", code))
                .andExpect(status().isGone())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"));
    }

    @Test
    void unknownCodeStillReturns404() throws Exception {
        mvc.perform(get("/{code}", "NotThere1")).andExpect(status().isNotFound());
    }

    @Test
    void readinessStaysUpAndHealthReportsDegraded() throws Exception {
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis.status").value("DEGRADED"));
    }
}
