package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jyothi.urlshortener.common.IpHashProperties;
import com.jyothi.urlshortener.common.IpHasher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.test.util.ReflectionTestUtils;

class ClickPublisherTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final String IP = "203.0.113.7";

    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final IpHasher ipHasher = new IpHasher(new IpHashProperties("test-secret"));
    private final ClickPublisher publisher =
            new ClickPublisher(events, ipHasher, Clock.fixed(NOW, ZoneOffset.UTC));
    private final Link link = linkWithId(42L);

    @Test
    void publishesEventWithHashedIpAndHeaders() {
        publisher.linkClicked(link, IP, "Mozilla/5.0", "https://ref.example/");

        ArgumentCaptor<LinkClickedEvent> captor = ArgumentCaptor.forClass(LinkClickedEvent.class);
        verify(events).publishEvent(captor.capture());
        LinkClickedEvent event = captor.getValue();
        assertThat(event.linkId()).isEqualTo(42L);
        assertThat(event.clickedAt()).isEqualTo(NOW);
        assertThat(event.ipHash()).isEqualTo(ipHasher.hash(IP));
        assertThat(event.userAgent()).isEqualTo("Mozilla/5.0");
        assertThat(event.referrer()).isEqualTo("https://ref.example/");
    }

    @Test
    void eventNeverContainsTheRawIp() {
        publisher.linkClicked(link, IP, null, null);

        ArgumentCaptor<LinkClickedEvent> captor = ArgumentCaptor.forClass(LinkClickedEvent.class);
        verify(events).publishEvent(captor.capture());
        assertThat(captor.getValue().toString()).doesNotContain(IP);
    }

    @Test
    void swallowsPublishFailures() {
        doThrow(new TaskRejectedException("queue full")).when(events).publishEvent(any(Object.class));

        assertThatCode(() -> publisher.linkClicked(link, IP, null, null)).doesNotThrowAnyException();
    }

    @Test
    void swallowsHashingFailuresWithoutPublishing() {
        IpHasher brokenHasher = mock(IpHasher.class);
        when(brokenHasher.hash(any())).thenThrow(new IllegalStateException("boom"));
        ClickPublisher withBrokenHasher = new ClickPublisher(events, brokenHasher, Clock.systemUTC());

        assertThatCode(() -> withBrokenHasher.linkClicked(link, IP, null, null)).doesNotThrowAnyException();
        verify(events, never()).publishEvent(any(Object.class));
    }

    private static Link linkWithId(long id) {
        Link link = new Link("abc1234", "https://example.com", NOW);
        ReflectionTestUtils.setField(link, "id", id);
        return link;
    }
}
