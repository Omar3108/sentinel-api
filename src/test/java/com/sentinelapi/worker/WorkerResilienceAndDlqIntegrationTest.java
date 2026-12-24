package com.sentinelapi.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.sentinelapi.AbstractIntegrationTest;
import com.sentinelapi.config.RabbitConfig;
import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.dto.CreateSourceRequest;
import com.sentinelapi.model.dto.ScanJobMessage;
import com.sentinelapi.model.dto.SourceResponse;
import com.sentinelapi.repository.SnapshotRepository;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.ScanDispatchService;
import com.sentinelapi.service.SourceService;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;

class WorkerResilienceAndDlqIntegrationTest extends AbstractIntegrationTest {

    private static HttpServer mockWebServer;
    private static int serverPort;
    private static final AtomicReference<String> currentHtml =
            new AtomicReference<>("<html><body><main id='price'>Pro Plan: $29/month</main></body></html>");

    @Autowired
    private SourceService sourceService;

    @Autowired
    private SourceRepository sourceRepository;

    @Autowired
    private SnapshotRepository snapshotRepository;

    @Autowired
    private ScanDispatchService scanDispatchService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private S3Client s3Client;

    @Value("${sentinel.minio.bucket}")
    private String bucketName;

    @BeforeAll
    static void startMockWebServer() throws Exception {
        mockWebServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockWebServer.createContext("/ok", exchange -> {
            byte[] bytes = currentHtml.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockWebServer.createContext("/broken", exchange -> {
            byte[] bytes = "Internal Server Error".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockWebServer.start();
        serverPort = mockWebServer.getAddress().getPort();
    }

    @AfterAll
    static void stopMockWebServer() {
        if (mockWebServer != null) {
            mockWebServer.stop(0);
        }
    }

    @BeforeEach
    void resetQueuesAndCircuitBreaker() {
        circuitBreakerRegistry.circuitBreaker("pageFetcher").reset();
        amqpAdmin.purgeQueue(RabbitConfig.SCAN_JOBS_QUEUE, false);
        amqpAdmin.purgeQueue(RabbitConfig.SCAN_JOBS_DLQ, false);
    }

    @Test
    void shouldStoreSnapshotInMinioOnceAndSkipDuplicateContentIdempotently() throws Exception {
        SourceResponse created = sourceService.createSource(new CreateSourceRequest(
                "Idempotency Pricing Test",
                "http://127.0.0.1:" + serverPort + "/ok?src=" + UUID.randomUUID(),
                "#price",
                60
        ));

        try {
            // 1st scan event -> stores snapshot in Postgres & MinIO
            scanDispatchService.enqueueScan(created.id());
            Snapshot firstSnapshot = awaitSnapshot(created.id(), Duration.ofSeconds(10));
            assertThat(firstSnapshot).isNotNull();
            assertThat(firstSnapshot.getExtractedText()).isEqualTo("Pro Plan: $29/month");

            // Verify raw HTML object actually exists in MinIO bucket
            var headObj = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucketName)
                    .key(firstSnapshot.getS3Key())
                    .build());
            assertThat(headObj.contentLength()).isGreaterThan(0L);

            // 2nd scan event with identical HTML -> idempotent skip (no duplicate snapshot)
            scanDispatchService.enqueueScan(created.id());
            Thread.sleep(1000);

            List<Snapshot> allForSource = snapshotRepository.findAll().stream()
                    .filter(s -> s.getSource().getId().equals(created.id()))
                    .toList();
            assertThat(allForSource).hasSize(1);
        } finally {
            sourceRepository.deleteById(created.id());
        }
    }

    @Test
    void shouldOpenCircuitBreakerAndRouteFailedMessageToDlq() throws Exception {
        SourceResponse brokenSource = sourceService.createSource(new CreateSourceRequest(
                "Broken Endpoint Test",
                "http://127.0.0.1:" + serverPort + "/broken?src=" + UUID.randomUUID(),
                null,
                60
        ));

        try {
            // Send 2 jobs (Job 1 makes 3 failed attempts; Job 2 makes 4th failed attempt -> opens CB; both land in DLQ)
            scanDispatchService.enqueueScan(brokenSource.id());
            scanDispatchService.enqueueScan(brokenSource.id());

            ScanJobMessage firstDlqMessage = awaitDlqMessageForSource(brokenSource.id(), Duration.ofSeconds(15));
            ScanJobMessage secondDlqMessage = awaitDlqMessageForSource(brokenSource.id(), Duration.ofSeconds(15));
            assertThat(firstDlqMessage).isNotNull();
            assertThat(secondDlqMessage).isNotNull();
            assertThat(firstDlqMessage.sourceId()).isEqualTo(brokenSource.id());
            assertThat(secondDlqMessage.sourceId()).isEqualTo(brokenSource.id());

            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("pageFetcher");
            assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        } finally {
            circuitBreakerRegistry.circuitBreaker("pageFetcher").reset();
            amqpAdmin.purgeQueue(RabbitConfig.SCAN_JOBS_DLQ, false);
            sourceRepository.deleteById(brokenSource.id());
        }
    }

    private Snapshot awaitSnapshot(UUID sourceId, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            var opt = snapshotRepository.findFirstBySourceIdOrderByCreatedAtDesc(sourceId);
            if (opt.isPresent()) {
                return opt.get();
            }
            Thread.sleep(150);
        }
        return null;
    }

    private ScanJobMessage awaitDlqMessageForSource(UUID expectedSourceId, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            Object msg = rabbitTemplate.receiveAndConvert(RabbitConfig.SCAN_JOBS_DLQ);
            if (msg instanceof ScanJobMessage scanJobMessage && expectedSourceId.equals(scanJobMessage.sourceId())) {
                return scanJobMessage;
            }
            if (msg == null) {
                Thread.sleep(200);
            }
        }
        return null;
    }
}
