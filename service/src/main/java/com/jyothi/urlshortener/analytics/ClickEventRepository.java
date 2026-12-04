package com.jyothi.urlshortener.analytics;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClickEventRepository extends JpaRepository<ClickEvent, Long> {

    long countByLinkId(Long linkId);

    /** Distinct visitors by IP hash. Clicks with an unknown IP ({@code NULL}) are not counted. */
    @Query("SELECT count(DISTINCT c.ipHash) FROM ClickEvent c WHERE c.linkId = :linkId")
    long countDistinctIpHashByLinkId(@Param("linkId") Long linkId);

    /** Clicks per calendar day in UTC, oldest first. Days without clicks are omitted. */
    @Query(value = """
            SELECT to_char(clicked_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS day, count(*) AS clicks
            FROM click_event
            WHERE url_mapping_id = :linkId
            GROUP BY day
            ORDER BY day
            """, nativeQuery = true)
    List<DailyClicksRow> countPerUtcDayByLinkId(@Param("linkId") Long linkId);

    /** Projection for {@link #countPerUtcDayByLinkId}; {@code day} is an ISO date string. */
    interface DailyClicksRow {
        String getDay();

        long getClicks();
    }
}
