package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.jyothi.urlshortener.MutableClock;
import com.jyothi.urlshortener.common.AppProperties;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

class LinkServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String URL = "https://example.com/page";
    private static final Duration MAX_HORIZON = Duration.ofDays(365);

    private final LinkRepository repository = mock(LinkRepository.class);
    private final ShortCodeGenerator generator = mock(ShortCodeGenerator.class);
    private final LinkLookup linkLookup = mock(LinkLookup.class);
    private final MutableClock clock = new MutableClock(NOW);
    private final LinkService service = new LinkService(
            repository,
            generator,
            new LongUrlValidator(new AppProperties(URI.create("https://sho.rt"))),
            new ShortCodeProperties(7, 3),
            clock,
            linkLookup,
            new LinkExpiryProperties(MAX_HORIZON));

    @Test
    void createStoresUrlUnderGeneratedCode() {
        when(generator.generate()).thenReturn("abc1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        Link link = service.create(URL);

        assertThat(link.getShortCode()).isEqualTo("abc1234");
        assertThat(link.getLongUrl()).isEqualTo(URL);
        assertThat(link.getCreatedAt()).isEqualTo(NOW);
        assertThat(link.getExpiresAt()).isNull();
        verify(repository, times(1)).saveAndFlush(any(Link.class));
    }

    @Test
    void createRetriesWithNewCodeOnCollision() {
        when(generator.generate()).thenReturn("taken01", "taken02", "free003");
        when(repository.saveAndFlush(any(Link.class)))
                .thenThrow(collision())
                .thenThrow(collision())
                .thenAnswer(inv -> inv.getArgument(0));

        Link link = service.create(URL);

        assertThat(link.getShortCode()).isEqualTo("free003");
        ArgumentCaptor<Link> saved = ArgumentCaptor.forClass(Link.class);
        verify(repository, times(3)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).extracting(Link::getShortCode)
                .containsExactly("taken01", "taken02", "free003");
    }

    @Test
    void createGivesUpAfterMaxAttempts() {
        when(generator.generate()).thenReturn("taken01", "taken02", "taken03", "never04");
        when(repository.saveAndFlush(any(Link.class))).thenThrow(collision());

        assertThatThrownBy(() -> service.create(URL))
                .isInstanceOf(ShortCodeExhaustedException.class)
                .satisfies(e -> assertThat(((ShortCodeExhaustedException) e).getStatusCode().value()).isEqualTo(503));
        verify(repository, times(3)).saveAndFlush(any(Link.class));
    }

    @Test
    void createDoesNotRetryOtherIntegrityViolations() {
        when(generator.generate()).thenReturn("abc1234");
        DataIntegrityViolationException other = new DataIntegrityViolationException("other",
                new ConstraintViolationException("check failed", null, "ck_url_mapping_long_url_length"));
        when(repository.saveAndFlush(any(Link.class))).thenThrow(other);

        assertThatThrownBy(() -> service.create(URL)).isSameAs(other);
        verify(repository, times(1)).saveAndFlush(any(Link.class));
    }

    @Test
    void createRejectsInvalidUrlWithoutSaving() {
        assertThatThrownBy(() -> service.create("ftp://example.com"))
                .isInstanceOf(InvalidUrlException.class);
        verify(repository, never()).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createRejectsSelfReferencingUrl() {
        assertThatThrownBy(() -> service.create("https://sho.rt/abc1234"))
                .isInstanceOf(InvalidUrlException.class)
                .hasMessage("URL must not point to this service.");
        verify(repository, never()).saveAndFlush(any(Link.class));
    }

    @Test
    void getByShortCodeReturnsLink() {
        Link link = new Link("abc1234", URL, NOW);
        when(repository.findByShortCode("abc1234")).thenReturn(Optional.of(link));

        assertThat(service.getByShortCode("abc1234")).isSameAs(link);
    }

    @Test
    void getByShortCodeThrowsWhenMissing() {
        when(repository.findByShortCode("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getByShortCode("missing"))
                .isInstanceOf(LinkNotFoundException.class)
                .hasMessageContaining("missing");
    }

    @Test
    void resolveReturnsCachedOrLoadedTarget() {
        LinkTarget target = new LinkTarget(7L, "abc1234", URL, null);
        when(linkLookup.findByShortCode("abc1234")).thenReturn(Optional.of(target));

        assertThat(service.resolve("abc1234")).isEqualTo(target);
    }

    @Test
    void resolveThrowsWhenMissing() {
        when(linkLookup.findByShortCode("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve("missing"))
                .isInstanceOf(LinkNotFoundException.class)
                .hasMessageContaining("missing");
    }

    // --- expiry: create ---

    @Test
    void createWithExpiryStoresUtcInstantTruncatedToMicros() {
        when(generator.generate()).thenReturn("abc1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        Link link = service.create(URL, "2026-06-01T12:00:00.123456789+02:00");

        assertThat(link.getExpiresAt()).isEqualTo(Instant.parse("2026-06-01T10:00:00.123456Z"));
        assertThat(service.isExpired(link)).isFalse();
    }

    @Test
    void createWithNullExpiryNeverExpires() {
        when(generator.generate()).thenReturn("abc1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        Link link = service.create(URL, null);

        assertThat(link.getExpiresAt()).isNull();
        clock.set(Instant.MAX);
        assertThat(service.isExpired(link)).isFalse();
    }

    @Test
    void createRejectsExpiryEqualToNow() {
        assertRejectedWithoutSaving(NOW.toString(), "expiresAt must be in the future.");
    }

    @Test
    void createRejectsExpiryInThePast() {
        assertRejectedWithoutSaving(NOW.minusMillis(1).toString(), "expiresAt must be in the future.");
        assertRejectedWithoutSaving("2020-01-01T00:00:00Z", "expiresAt must be in the future.");
    }

    @Test
    void createAcceptsExpiryOneMicrosecondAfterNow() {
        when(generator.generate()).thenReturn("abc1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.create(URL, NOW.plusNanos(1_000).toString()).getExpiresAt())
                .isEqualTo(NOW.plusNanos(1_000));
    }

    @Test
    void createAcceptsExpiryExactlyAtMaxHorizon() {
        when(generator.generate()).thenReturn("abc1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        Instant horizon = NOW.plus(MAX_HORIZON);
        assertThat(service.create(URL, horizon.toString()).getExpiresAt()).isEqualTo(horizon);
    }

    @Test
    void createRejectsExpiryBeyondMaxHorizon() {
        assertRejectedWithoutSaving(NOW.plus(MAX_HORIZON).plusMillis(1).toString(),
                "expiresAt must be at most PT8760H in the future.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-01T00:00:00", "1798761600", "garbage"})
    void createRejectsMalformedExpiry(String raw) {
        assertRejectedWithoutSaving(raw,
                "expiresAt must be an ISO-8601 date-time with an offset, e.g. 2027-01-01T00:00:00Z.");
    }

    @Test
    void createValidatesUrlBeforeExpiry() {
        assertThatThrownBy(() -> service.create("ftp://example.com", "garbage"))
                .isInstanceOf(InvalidUrlException.class);
        verify(repository, never()).saveAndFlush(any(Link.class));
    }

    // --- expiry: resolve and isExpired at the boundary ---

    @Test
    void resolveReturnsTargetOneMillisecondBeforeExpiry() {
        LinkTarget target = expiringTarget();
        clock.set(target.expiresAt().minusMillis(1));

        assertThat(service.resolve("abc1234")).isEqualTo(target);
    }

    @Test
    void resolveThrowsGoneWithNoStoreExactlyAtExpiry() {
        LinkTarget target = expiringTarget();
        clock.set(target.expiresAt());

        assertGone(target);
    }

    @Test
    void resolveThrowsGoneOneMillisecondAfterExpiry() {
        LinkTarget target = expiringTarget();
        clock.set(target.expiresAt().plusMillis(1));

        assertGone(target);
    }

    @Test
    void resolveNeverExpiresWithoutExpiry() {
        LinkTarget target = new LinkTarget(7L, "abc1234", URL, null);
        when(linkLookup.findByShortCode("abc1234")).thenReturn(Optional.of(target));
        clock.set(Instant.parse("2999-01-01T00:00:00Z"));

        assertThat(service.resolve("abc1234")).isEqualTo(target);
    }

    @Test
    void isExpiredUsesTheSameBoundaryAsResolve() {
        Instant expiresAt = NOW.plusSeconds(60);
        Link link = new Link("abc1234", URL, NOW, expiresAt);

        clock.set(expiresAt.minusMillis(1));
        assertThat(service.isExpired(link)).isFalse();
        clock.set(expiresAt);
        assertThat(service.isExpired(link)).isTrue();
        clock.set(expiresAt.plusMillis(1));
        assertThat(service.isExpired(link)).isTrue();
    }

    @Test
    void expiryPropertiesRejectZeroAndNegativeHorizon() {
        assertThatIllegalArgumentException().isThrownBy(() -> new LinkExpiryProperties(Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> new LinkExpiryProperties(Duration.ofDays(-1)));
        assertThat(new LinkExpiryProperties(Duration.ofSeconds(1)).maxHorizon()).isEqualTo(Duration.ofSeconds(1));
    }

    private LinkTarget expiringTarget() {
        LinkTarget target = new LinkTarget(7L, "abc1234", URL, NOW.plusSeconds(60));
        when(linkLookup.findByShortCode("abc1234")).thenReturn(Optional.of(target));
        return target;
    }

    private void assertGone(LinkTarget target) {
        assertThatThrownBy(() -> service.resolve("abc1234"))
                .isInstanceOf(LinkExpiredException.class)
                .hasMessage("Link 'abc1234' expired at " + target.expiresAt() + ".")
                .satisfies(e -> {
                    LinkExpiredException ex = (LinkExpiredException) e;
                    assertThat(ex.getStatusCode().value()).isEqualTo(410);
                    assertThat(ex.getBody().getTitle()).isEqualTo("Link expired");
                    assertThat(ex.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
                });
    }

    private void assertRejectedWithoutSaving(String expiresAt, String detail) {
        assertThatThrownBy(() -> service.create(URL, expiresAt))
                .isInstanceOf(InvalidExpiryException.class)
                .hasMessage(detail)
                .satisfies(e -> assertThat(((InvalidExpiryException) e).getStatusCode().value()).isEqualTo(400));
        verify(repository, never()).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    private static DataIntegrityViolationException collision() {
        return new DataIntegrityViolationException("duplicate key",
                new ConstraintViolationException("duplicate key", null, LinkService.SHORT_CODE_CONSTRAINT));
    }
}
