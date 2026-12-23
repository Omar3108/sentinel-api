package com.sentinelapi.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sentinelapi.AbstractIntegrationTest;
import com.sentinelapi.model.dto.CreateSourceRequest;
import com.sentinelapi.model.dto.SourceResponse;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.ScanDispatchService;
import com.sentinelapi.service.SourceService;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

class ObservabilityIntegrationTest extends AbstractIntegrationTest {

    private static HttpServer server;
    private static int port;

    @Autowired
    private TestTraceCaptureProcessor traceCaptureProcessor;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Tracer tracer;

    @Autowired
    private SourceService sourceService;

    @Autowired
    private SourceRepository sourceRepository;

    @Autowired
    private ScanDispatchService scanDispatchService;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeAll
    static void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/trace", exchange -> {
            byte[] body = "<html><body>Trace test content v1</body></html>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldExposePrometheusMetricsEndpoint() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("jvm_memory_used_bytes");
        assertThat(body).contains("resilience4j_circuitbreaker_state");
    }

    @Test
    void shouldPropagateOpenTelemetryTraceIdFromProducerThroughRabbitMqToWorker() throws Exception {
        circuitBreakerRegistry.circuitBreaker("pageFetcher").reset();
        traceCaptureProcessor.clear();

        SourceResponse source = sourceService.createSource(new CreateSourceRequest(
                "OTel Trace Propagation Test",
                "http://127.0.0.1:" + port + "/trace?id=" + UUID.randomUUID(),
                null,
                60
        ));

        Span parentSpan = tracer.nextSpan().name("http-scan-trigger").start();
        String expectedTraceId = parentSpan.context().traceId();

        try {
            try (Tracer.SpanInScope ws = tracer.withSpan(parentSpan)) {
                scanDispatchService.enqueueScan(source.id());
            } finally {
                parentSpan.end();
            }

            String workerObservedTraceId = traceCaptureProcessor.pollTraceId(10, TimeUnit.SECONDS);
            assertThat(workerObservedTraceId).isEqualTo(expectedTraceId);
        } finally {
            sourceRepository.deleteById(source.id());
        }
    }
}
