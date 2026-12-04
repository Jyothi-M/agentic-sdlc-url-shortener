package com.jyothi.urlshortener.analytics;

import com.jyothi.urlshortener.analytics.ClickStatsResponse.DailyClicks;
import com.jyothi.urlshortener.link.Link;
import com.jyothi.urlshortener.link.LinkService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Aggregates recorded clicks into per-link statistics. */
@Service
public class ClickStatsService {

    private final LinkService linkService;
    private final ClickEventRepository repository;

    public ClickStatsService(LinkService linkService, ClickEventRepository repository) {
        this.linkService = linkService;
        this.repository = repository;
    }

    /** @throws com.jyothi.urlshortener.link.LinkNotFoundException if no link has this short code */
    @Transactional(readOnly = true)
    public ClickStatsResponse getStats(String shortCode) {
        Link link = linkService.getByShortCode(shortCode);
        List<DailyClicks> perDay = repository.countPerUtcDayByLinkId(link.getId()).stream()
                .map(row -> new DailyClicks(LocalDate.parse(row.getDay()), row.getClicks()))
                .toList();
        return new ClickStatsResponse(
                link.getShortCode(),
                repository.countByLinkId(link.getId()),
                repository.countDistinctIpHashByLinkId(link.getId()),
                perDay,
                link.getExpiresAt(),
                linkService.isExpired(link));
    }
}
