package com.sentinelapi.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sentinelapi.AbstractIntegrationTest;
import com.sentinelapi.repository.SourceRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class SourceControllerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SourceRepository sourceRepository;

    @Test
    void shouldCreateAndListSourcesAndRejectInvalidInput() throws Exception {
        String uniqueUrl = "https://example.com/pricing-" + UUID.randomUUID();
        String payload = """
                {
                  "name": "Example Pricing Page",
                  "url": "%s",
                  "cssSelector": "main.pricing",
                  "checkIntervalMinutes": 30
                }
                """.formatted(uniqueUrl);

        mockMvc.perform(post("/api/v1/sources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Example Pricing Page"))
                .andExpect(jsonPath("$.url").value(uniqueUrl))
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(get("/api/v1/sources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.url == '%s')]".formatted(uniqueUrl)).exists());

        // Duplicate URL -> 409 Conflict
        mockMvc.perform(post("/api/v1/sources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        // Invalid URL -> 400 Bad Request
        mockMvc.perform(post("/api/v1/sources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "",
                                  "url": "not-a-valid-url"
                                }
                                """))
                .andExpect(status().isBadRequest());
    }
}
