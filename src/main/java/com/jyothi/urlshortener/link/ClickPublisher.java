package com.jyothi.urlshortener.link;

import com.jyothi.urlshortener.common.IpHasher;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Announces redirects as {@link LinkClickedEvent}s. Best-effort: it never throws, so a broken
 * analytics pipeline can never break a redirect.
 *
 * <p>The IP is hashed here, on the request thread, so the raw address never enters the event.
 */
@Component
public class ClickPublisher {

    private static final Logger log = LoggerFactory.getLogger(ClickPublisher.class);

    private final ApplicationEventPublisher events;
    private final IpHasher ipHasher;
    private final Clock clock;

    public ClickPublisher(ApplicationEventPublisher events, IpHasher ipHasher, Clock clock) {
        this.events = events;
        this.ipHasher = ipHasher;
        this.clock = clock;
    }

    public void linkClicked(Link link, String clientIp, String userAgent, String referrer) {
        try {
            events.publishEvent(new LinkClickedEvent(
                    link.getId(), clock.instant(), ipHasher.hash(clientIp), userAgent, referrer));
        } catch (RuntimeException e) {
            // Deliberately does not log the IP. Covers hashing failures and a full async queue.
            log.warn("Could not record click for link {}: {}", link.getId(), e.toString());
        }
    }
}
