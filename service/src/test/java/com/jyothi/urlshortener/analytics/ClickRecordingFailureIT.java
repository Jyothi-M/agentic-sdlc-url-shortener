package com.jyothi.urlshortener.analytics;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jyothi.urlshortener.IntegrationTestBase;
import com.jyothi.urlshortener.common.IpHasher;
import com.jyothi.urlshortener.link.Link;
import com.jyothi.urlshortener.link.LinkRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Click recording is best-effort: whether it fails on the request thread (hashing) or in the
 * background (database write), the redirect must still return 302.
 */
@AutoConfigureMockMvc
class ClickRecordingFailureIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository links;

    @MockitoBean
    ClickEventRepository clicks;

    @MockitoBean
    IpHasher ipHasher;

    @Test
    void redirectSucceedsWhenSavingTheClickFails() throws Exception {
        when(ipHasher.hash(any())).thenReturn("a".repeat(64));
        when(clicks.save(any())).thenThrow(new DataAccessResourceFailureException("database down"));
        Link link = links.saveAndFlush(new Link("FailDb1", "https://example.com/db", Instant.now()));

        mvc.perform(get("/{code}", link.getShortCode()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/db"));

        verify(clicks, timeout(5_000)).save(any());  // the failing write really was attempted
    }

    @Test
    void redirectSucceedsWhenRecordingFailsOnRequestThread() throws Exception {
        when(ipHasher.hash(any())).thenThrow(new IllegalStateException("hashing broken"));
        Link link = links.saveAndFlush(new Link("FailHs1", "https://example.com/hash", Instant.now()));

        mvc.perform(get("/{code}", link.getShortCode()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/hash"));
    }
}
