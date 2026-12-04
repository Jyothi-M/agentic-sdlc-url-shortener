package com.jyothi.urlshortener.link;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jyothi.urlshortener.IntegrationTestBase;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Forces short code collisions against the real unique constraint, proving that the service
 * recognises Postgres' violation and retries, then returns 503 once attempts run out.
 */
@AutoConfigureMockMvc
class ShortCodeCollisionIT extends IntegrationTestBase {

    private static final String TAKEN = "Taken01";
    private static final String REQUEST = "{\"url\":\"https://example.com/collide\"}";

    @Autowired
    MockMvc mvc;

    @Autowired
    LinkRepository repository;

    @MockitoBean
    ShortCodeGenerator generator;

    @BeforeEach
    void seedTakenCode() {
        if (repository.findByShortCode(TAKEN).isEmpty()) {
            repository.saveAndFlush(new Link(TAKEN, "https://example.com/existing", Instant.now()));
        }
    }

    @Test
    void retriesAfterCollisionAndSucceeds() throws Exception {
        when(generator.generate()).thenReturn(TAKEN, TAKEN, "Free002");

        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value("Free002"));
    }

    @Test
    void returns503WhenEveryAttemptCollides() throws Exception {
        when(generator.generate()).thenReturn(TAKEN);

        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Short code unavailable"));
    }
}
