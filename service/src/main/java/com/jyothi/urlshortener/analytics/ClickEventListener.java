package com.jyothi.urlshortener.analytics;

import com.jyothi.urlshortener.link.LinkClickedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Stores a {@link ClickEvent} for every {@link LinkClickedEvent}, off the request thread.
 *
 * <p>Best-effort: failures are logged and dropped so they never reach the redirect. A crash can
 * lose in-flight clicks (see REQUIREMENTS.md, assumption 7).
 */
@Component
class ClickEventListener {

    private static final Logger log = LoggerFactory.getLogger(ClickEventListener.class);

    private final ClickEventRepository repository;

    ClickEventListener(ClickEventRepository repository) {
        this.repository = repository;
    }

    @Async
    @EventListener
    public void onLinkClicked(LinkClickedEvent event) {
        try {
            repository.save(new ClickEvent(
                    event.linkId(), event.clickedAt(), event.ipHash(), event.userAgent(), event.referrer()));
        } catch (RuntimeException e) {
            log.warn("Dropped click for link {}: {}", event.linkId(), e.toString());
        }
    }
}
