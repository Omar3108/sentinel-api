package com.sentinelapi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentinelapi.AbstractIntegrationTest;
import com.sentinelapi.config.RabbitConfig;
import com.sentinelapi.model.dto.AlertDigestResponse;
import com.sentinelapi.model.dto.CreateSourceRequest;
import com.sentinelapi.model.dto.SourceResponse;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.AlertService;
import com.sentinelapi.service.SourceService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

class CacheAndRateLimitIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SourceService sourceService;

    @Autowired
    private SourceRepository sourceRepository;

    @Autowired
    private AlertService alertService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @BeforeEach
    void clearCache() {
        alertService.evictDigestCache();
    }

    @Test
    void shouldServeSecondDigestRequestFromRedisCache() throws Exception {
        MvcResult first = mockMvc.perform(get("/api/v1/alerts/digest?hours=24&limit=20"))
                .andExpect(status().isOk())
                .andReturn();

        AlertDigestResponse firstDigest = objectMapper.readValue(
                first.getResponse().getContentAsString(), AlertDigestResponse.class);

        Boolean existsInRedis = redisTemplate.hasKey("sentinel:cache:alerts_digest::24-20");
        assertThat(existsInRedis).isTrue();

        MvcResult second = mockMvc.perform(get("/api/v1/alerts/digest?hours=24&limit=20"))
                .andExpect(status().isOk())
                .andReturn();

        AlertDigestResponse secondDigest = objectMapper.readValue(
                second.getResponse().getContentAsString(), AlertDigestResponse.class);

        // Cached response preserves the exact generatedAt timestamp from the first computation
        assertThat(secondDigest.generatedAt()).isEqualTo(firstDigest.generatedAt());
    }

    @Test
    void shouldReturn429TooManyRequestsWhenScanLimitExceeded() throws Exception {
        SourceResponse created = sourceService.createSource(new CreateSourceRequest(
                "Rate Limit Test Source",
                "https://example.com/rate-limit-" + UUID.randomUUID(),
                null,
                60
        ));

        try {
            String clientIp = "203.0.113." + (int) (Math.random() * 200 + 1);

            // Default scan-capacity is 5 requests per 60 seconds
            for (int i = 0; i < 5; i++) {
                mockMvc.perform(post("/api/v1/sources/" + created.id() + "/scan")
                                .header("X-Forwarded-For", clientIp))
                        .andExpect(status().isAccepted())
                        .andExpect(header().exists("X-Rate-Limit-Remaining"));
            }

            // 6th request within window must receive HTTP 429 Too Many Requests
            mockMvc.perform(post("/api/v1/sources/" + created.id() + "/scan")
                            .header("X-Forwarded-For", clientIp))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().exists("Retry-After"));
        } finally {
            sourceRepository.deleteById(created.id());
            Thread.sleep(300);
            amqpAdmin.purgeQueue(RabbitConfig.SCAN_JOBS_QUEUE, false);
            amqpAdmin.purgeQueue(RabbitConfig.SCAN_JOBS_DLQ, false);
        }
    }
}
