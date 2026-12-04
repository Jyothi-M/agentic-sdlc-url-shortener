package com.jyothi.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jyothi.urlshortener.link.Link;
import com.jyothi.urlshortener.link.LinkClickedEvent;
import com.jyothi.urlshortener.link.LinkRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Tests that need to control application startup or shutdown, so they build their own context
 * instead of using a cached {@code @SpringBootTest} one. They reuse the shared containers.
 */
class StandaloneContextIT {

    private static final String DEFAULT_SECRET = "local-dev-only-change-me";

    @Test
    void startupFailsWithDefaultIpHashSecretOutsideDevProfiles() {
        assertThatThrownBy(() -> app(DEFAULT_SECRET, "prod").close())
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.analytics.ip-hash-secret is the development default");
    }

    @Test
    void startupSucceedsWithCustomIpHashSecret() {
        try (ConfigurableApplicationContext ctx = app("a-real-production-secret", "prod")) {
            assertThat(ctx.isActive()).isTrue();
        }
    }

    @Test
    void queuedClicksAreSavedOnGracefulShutdown() {
        int queued = 500;
        long linkId;
        // One worker thread, so most events are still queued when close() starts.
        try (ConfigurableApplicationContext ctx = app(DEFAULT_SECRET, "test",
                "--spring.task.execution.pool.core-size=1", "--spring.task.execution.pool.max-size=1")) {
            Link link = ctx.getBean(LinkRepository.class)
                    .saveAndFlush(new Link("Shutdn" + System.nanoTime() % 100_000, "https://example.com", Instant.now()));
            linkId = link.getId();
            for (int i = 0; i < queued; i++) {
                ctx.publishEvent(new LinkClickedEvent(linkId, Instant.now(), null, "agent-" + i, null));
            }
        }

        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                IntegrationTestBase.POSTGRES.getJdbcUrl(),
                IntegrationTestBase.POSTGRES.getUsername(),
                IntegrationTestBase.POSTGRES.getPassword()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM click_event WHERE url_mapping_id = ?",
                Integer.class, linkId)).isEqualTo(queued);
    }

    /**
     * Starts the app against the shared containers. Settings are passed as command-line arguments
     * because those override application.yml (builder "properties" are only defaults).
     */
    private static ConfigurableApplicationContext app(String ipHashSecret, String profile, String... extraArgs) {
        List<String> args = new ArrayList<>(List.of(
                "--spring.datasource.url=" + IntegrationTestBase.POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + IntegrationTestBase.POSTGRES.getUsername(),
                "--spring.datasource.password=" + IntegrationTestBase.POSTGRES.getPassword(),
                "--spring.data.redis.host=" + IntegrationTestBase.REDIS.getHost(),
                "--spring.data.redis.port=" + IntegrationTestBase.REDIS.getMappedPort(6379),
                "--app.analytics.ip-hash-secret=" + ipHashSecret,
                "--spring.profiles.active=" + profile));
        args.addAll(List.of(extraArgs));
        return new SpringApplicationBuilder(UrlShortenerApplication.class)
                .web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
    }
}
