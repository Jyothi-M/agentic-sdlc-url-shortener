package com.jyothi.urlshortener.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jyothi.urlshortener.link.LinkClickedEvent;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

class ClickEventListenerTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String IP_HASH = "a".repeat(64);

    private final ClickEventRepository repository = mock(ClickEventRepository.class);
    private final ClickEventListener listener = new ClickEventListener(repository);

    @Test
    void savesClickFromEvent() {
        listener.onLinkClicked(new LinkClickedEvent(42L, NOW, IP_HASH, "Mozilla/5.0", "https://ref.example/"));

        ClickEvent saved = savedClick();
        assertThat(saved.getLinkId()).isEqualTo(42L);
        assertThat(saved.getClickedAt()).isEqualTo(NOW);
        assertThat(saved.getIpHash()).isEqualTo(IP_HASH);
        assertThat(saved.getUserAgent()).isEqualTo("Mozilla/5.0");
        assertThat(saved.getReferrer()).isEqualTo("https://ref.example/");
    }

    @Test
    void truncatesLongHeaders() {
        listener.onLinkClicked(new LinkClickedEvent(42L, NOW, IP_HASH, "u".repeat(600), "r".repeat(3000)));

        ClickEvent saved = savedClick();
        assertThat(saved.getUserAgent()).hasSize(ClickEvent.USER_AGENT_MAX_LENGTH);
        assertThat(saved.getReferrer()).hasSize(ClickEvent.REFERRER_MAX_LENGTH);
    }

    @Test
    void keepsMissingValuesNull() {
        listener.onLinkClicked(new LinkClickedEvent(42L, NOW, null, null, null));

        ClickEvent saved = savedClick();
        assertThat(saved.getIpHash()).isNull();
        assertThat(saved.getUserAgent()).isNull();
        assertThat(saved.getReferrer()).isNull();
    }

    @Test
    void swallowsSaveFailures() {
        when(repository.save(any())).thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatCode(() -> listener.onLinkClicked(new LinkClickedEvent(42L, NOW, IP_HASH, null, null)))
                .doesNotThrowAnyException();
    }

    @Test
    void truncateDoesNotSplitSurrogatePair() {
        String emoji = "😀"; // one character, two UTF-16 chars
        String value = "a".repeat(9) + emoji;

        assertThat(ClickEvent.truncate(value, 10)).isEqualTo("a".repeat(9));
        assertThat(ClickEvent.truncate(value, 11)).isEqualTo(value);
    }

    private ClickEvent savedClick() {
        ArgumentCaptor<ClickEvent> captor = ArgumentCaptor.forClass(ClickEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }
}
