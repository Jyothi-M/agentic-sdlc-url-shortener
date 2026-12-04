package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jyothi.urlshortener.common.AppProperties;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

class LinkServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String URL = "https://example.com/page";

    private final LinkRepository repository = mock(LinkRepository.class);
    private final ShortCodeGenerator generator = mock(ShortCodeGenerator.class);
    private final LinkLookup linkLookup = mock(LinkLookup.class);
    private final LinkService service = new LinkService(
            repository,
            generator,
            new LongUrlValidator(new AppProperties(URI.create("https://sho.rt"))),
            new AliasValidator(),
            new ShortCodeProperties(7, 3),
            Clock.fixed(NOW, ZoneOffset.UTC),
            linkLookup);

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
    void createWithAliasStoresUrlUnderAliasWithoutGenerating() {
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        Link link = service.create(URL, "Spring-Sale_26");

        assertThat(link.getShortCode()).isEqualTo("Spring-Sale_26");
        assertThat(link.getLongUrl()).isEqualTo(URL);
        assertThat(link.getCreatedAt()).isEqualTo(NOW);
        verify(repository, times(1)).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createWithNullAliasGeneratesCode() {
        when(generator.generate()).thenReturn("gen1234");
        when(repository.saveAndFlush(any(Link.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.create(URL, null).getShortCode()).isEqualTo("gen1234");
        verify(generator, times(1)).generate();
    }

    @Test
    void createWithTakenAliasThrows409WithoutRetryOrFallback() {
        when(repository.saveAndFlush(any(Link.class))).thenThrow(collision());

        assertThatThrownBy(() -> service.create(URL, "taken-alias"))
                .isInstanceOfSatisfying(AliasTakenException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getBody().getTitle()).isEqualTo("Alias already in use");
                    assertThat(e.getBody().getDetail()).isEqualTo("Alias 'taken-alias' is already in use.");
                    assertThat(e.getAlias()).isEqualTo("taken-alias");
                });
        verify(repository, times(1)).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createWithAliasRethrowsOtherIntegrityViolations() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("other",
                new ConstraintViolationException("check failed", null, "ck_url_mapping_long_url_length"));
        when(repository.saveAndFlush(any(Link.class))).thenThrow(other);

        assertThatThrownBy(() -> service.create(URL, "my-alias")).isSameAs(other);
        verify(repository, times(1)).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createWithAliasRethrowsIntegrityViolationWithoutConstraintCause() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("no cause");
        when(repository.saveAndFlush(any(Link.class))).thenThrow(other);

        assertThatThrownBy(() -> service.create(URL, "my-alias")).isSameAs(other);
    }

    @Test
    void createWithInvalidAliasThrows400WithoutSaving() {
        assertThatThrownBy(() -> service.create(URL, "a.b"))
                .isInstanceOfSatisfying(InvalidAliasException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verify(repository, never()).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createWithBlankAliasIsRejectedNotTreatedAsAbsent() {
        assertThatThrownBy(() -> service.create(URL, "")).isInstanceOf(InvalidAliasException.class);
        assertThatThrownBy(() -> service.create(URL, "   ")).isInstanceOf(InvalidAliasException.class);
        verify(repository, never()).saveAndFlush(any(Link.class));
        verify(generator, never()).generate();
    }

    @Test
    void createWithReservedAliasThrows400WithoutSaving() {
        assertThatThrownBy(() -> service.create(URL, "Admin"))
                .isInstanceOf(InvalidAliasException.class)
                .hasMessage("Alias 'Admin' is reserved.");
        verify(repository, never()).saveAndFlush(any(Link.class));
    }

    @Test
    void createValidatesUrlBeforeAlias() {
        assertThatThrownBy(() -> service.create("ftp://example.com", "valid-alias"))
                .isInstanceOf(InvalidUrlException.class);
        assertThatThrownBy(() -> service.create("ftp://example.com", "a.b"))
                .isInstanceOf(InvalidUrlException.class);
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
        LinkTarget target = new LinkTarget(7L, "abc1234", URL);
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

    private static DataIntegrityViolationException collision() {
        return new DataIntegrityViolationException("duplicate key",
                new ConstraintViolationException("duplicate key", null, LinkService.SHORT_CODE_CONSTRAINT));
    }
}
