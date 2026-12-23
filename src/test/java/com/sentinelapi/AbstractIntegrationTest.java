package com.sentinelapi;

import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@TestPropertySource(properties = {
        "sentinel.scanner.scheduler-enabled=false",
        "sentinel.ai.enabled=false",
        "sentinel.telegram.enabled=false",
        "resilience4j.timelimiter.instances.pageFetcher.timeout-duration=1000ms",
        "resilience4j.retry.instances.pageFetcher.wait-duration=100ms"
})
public abstract class AbstractIntegrationTest {
}
