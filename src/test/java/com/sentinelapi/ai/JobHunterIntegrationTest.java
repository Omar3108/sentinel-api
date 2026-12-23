package com.sentinelapi.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sentinelapi.AbstractIntegrationTest;
import com.sentinelapi.model.Alert;
import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.Source;
import com.sentinelapi.repository.AlertRepository;
import com.sentinelapi.repository.SnapshotRepository;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.AlertService;
import com.sentinelapi.service.TelegramNotificationService;
import com.sentinelapi.worker.WebPageFetcher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

class JobHunterIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WebPageFetcher webPageFetcher;

    @Autowired
    private SourceRepository sourceRepository;

    @Autowired
    private SnapshotRepository snapshotRepository;

    @Autowired
    private AlertRepository alertRepository;

    @Autowired
    private AlertService alertService;

    @Autowired
    private AlertVectorStoreService vectorStoreService;

    @Autowired
    private TelegramNotificationService telegramNotificationService;

    @Test
    void shouldFilterRssVacanciesOlderThan7DaysAndPreserveDirectLinks() {
        String twoDaysAgo = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(2));
        String fifteenDaysAgo = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(15));

        String rssFeed = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0">
                  <channel>
                    <title>Remote Tech Jobs</title>
                    <item>
                      <title>Java Spring Boot Backend Developer (Remote LATAM)</title>
                      <link>https://jobs.example.com/java-backend-2026</link>
                      <pubDate>%s</pubDate>
                      <description><![CDATA[<p>Build microservices with Java 21, Spring Boot, PostgreSQL and Docker.</p>]]></description>
                    </item>
                    <item>
                      <title>Old Legacy Java Role (Expired)</title>
                      <link>https://jobs.example.com/old-java-role</link>
                      <pubDate>%s</pubDate>
                      <description>Posted more than two weeks ago.</description>
                    </item>
                  </channel>
                </rss>
                """.formatted(twoDaysAgo, fifteenDaysAgo);

        String extracted = webPageFetcher.parseContent(
                rssFeed, "https://jobs.example.com/rss", null, true, 7);

        assertThat(extracted)
                .contains("Java Spring Boot Backend Developer (Remote LATAM)")
                .contains("https://jobs.example.com/java-backend-2026")
                .doesNotContain("Old Legacy Java Role");
    }

    @Test
    void shouldPreserveDirectJobLinksWhenParsingHtmlJobBoard() {
        String html = """
                <html><body>
                  <section class="jobs">
                    <a href="/careers/backend-java-engineer">Backend Java Engineer - Remote</a>
                  </section>
                </body></html>
                """;

        String extracted = webPageFetcher.parseContent(
                html, "https://boards.example.com/company", ".jobs", true, 7);

        assertThat(extracted)
                .contains("Backend Java Engineer - Remote")
                .contains("https://boards.example.com/careers/backend-java-engineer");
    }

    @Test
    @Transactional
    void shouldCreateJobHunterSourceViaApiAndPersistVerifiedJobMatchWithDirectUrl() throws Exception {
        String uniqueUrl = "https://jobs.example.com/feed-" + UUID.randomUUID() + ".rss";
        mockMvc.perform(post("/api/v1/sources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Get on Board Java",
                                  "url": "%s",
                                  "checkIntervalMinutes": 60,
                                  "filterCriteria": "Backend Java / Spring Boot remoto en LATAM, Junior o Mid",
                                  "maxAgeDays": 7
                                }
                                """.formatted(uniqueUrl)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.filterCriteria").value("Backend Java / Spring Boot remoto en LATAM, Junior o Mid"))
                .andExpect(jsonPath("$.maxAgeDays").value(7));

        Source source = sourceRepository.save(new Source(
                "RemoteOK Java RSS",
                "https://remoteok.example.com/rss-" + UUID.randomUUID(),
                null,
                60,
                "Backend Java / Spring Boot remoto",
                7
        ));

        Snapshot current = snapshotRepository.save(new Snapshot(
                source,
                "hash-job-1",
                "s3/job-1.xml",
                "[VACANTE] Java Spring Boot Backend Developer | Publicada: 2026-12-20 | URL: https://remoteok.example.com/apply/123 | Detalle: Remoto LATAM"
        ));

        ChangeAnalyzer stubJobAnalyzer = new ChangeAnalyzer() {
            @Override
            public ChangeAnalysis analyze(String s, String p, String c) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<ChangeAnalysis> analyzeJobMatches(
                    String sourceName, String filterCriteria, int maxAgeDays, java.time.LocalDate today, String prev, String curr) {
                return List.of(
                        new ChangeAnalysis(
                                true,
                                "HIGH",
                                "JOB_MATCH",
                                "Nueva vacante remota de Java Spring Boot en LATAM.",
                                "Java Spring Boot Backend Developer",
                                "https://remoteok.example.com/apply/123"
                        ),
                        // Hallucinated match that must be blocked by deterministic guardrail
                        new ChangeAnalysis(
                                true,
                                "HIGH",
                                "JOB_MATCH",
                                "Vacante inventada",
                                "Staff Rust Blockchain Architect $300k",
                                "https://fake.example.com/999"
                        )
                );
            }
        };

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        AiSnapshotChangeProcessor processor = new AiSnapshotChangeProcessor(
                stubJobAnalyzer,
                alertRepository,
                alertService,
                vectorStoreService,
                telegramNotificationService,
                meterRegistry,
                true
        );

        List<Alert> alerts = processor.processJobHunterComparison(source, null, current);
        assertThat(alerts).hasSize(1);
        assertThat(alerts.getFirst().getCategory()).isEqualTo("JOB_MATCH");
        assertThat(alerts.getFirst().getTargetUrl()).isEqualTo("https://remoteok.example.com/apply/123");
        assertThat(meterRegistry.get("sentinel.ai.guardrail.blocked").counter().count()).isEqualTo(1.0);

        String formattedTelegram = telegramNotificationService.formatMessage(alerts.getFirst());
        assertThat(formattedTelegram)
                .contains("Nueva Vacante para Ti")
                .contains("Aplicar aquí: https://remoteok.example.com/apply/123");
    }
}
