package com.sentinelapi.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.sentinelapi.worker.WebPageFetcher;
import java.time.ZonedDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;

class JobHunterUnitTest {

    private final WebPageFetcher fetcher = new WebPageFetcher();

    @Test
    void shouldKeepRssVacanciesWithin7DaysAndDropOlderOnes() {
        String threeDaysAgo = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(3));
        String tenDaysAgo = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(10));

        String rss = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0">
                  <channel>
                    <item>
                      <title>Java Spring Boot Developer - Remote</title>
                      <link>https://jobs.example.com/java-fresh</link>
                      <pubDate>%s</pubDate>
                      <description>Java 21 + Spring Boot + PostgreSQL</description>
                    </item>
                    <item>
                      <title>Expired Java Role (10 days old)</title>
                      <link>https://jobs.example.com/java-expired</link>
                      <pubDate>%s</pubDate>
                      <description>Older than 7 days</description>
                    </item>
                  </channel>
                </rss>
                """.formatted(threeDaysAgo, tenDaysAgo);

        String extracted = fetcher.parseContent(rss, "https://jobs.example.com/rss", null, true, 7);

        assertThat(extracted)
                .contains("Java Spring Boot Developer - Remote")
                .contains("https://jobs.example.com/java-fresh")
                .doesNotContain("Expired Java Role");
    }

    @Test
    void shouldPreserveDirectLinksInHtmlJobBoardsAndVerifyEvidenceGuardrail() {
        String html = """
                <html><body>
                  <div class="vacancies">
                    <a href="/jobs/42">Backend Java Engineer (LATAM Remote)</a>
                  </div>
                </body></html>
                """;

        String extracted = fetcher.parseContent(html, "https://portal.example.com", ".vacancies", true, 7);

        assertThat(extracted)
                .contains("Backend Java Engineer (LATAM Remote)")
                .contains("https://portal.example.com/jobs/42");
        assertThat(AiGuardrails.isEvidenceVerified("Backend Java Engineer (LATAM Remote)", extracted)).isTrue();
        assertThat(AiGuardrails.isEvidenceVerified("Fake Principal Go Architect", extracted)).isFalse();
    }
}
