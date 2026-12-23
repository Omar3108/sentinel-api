package com.sentinelapi.worker;

import com.sentinelapi.model.dto.FetchedPage;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WebPageFetcher {

    private static final int MAX_FEED_ITEMS = 40;
    private static final int MAX_SNIPPET_CHARS = 220;

    private final RestClient restClient;
    private final ExecutorService fetchExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public WebPageFetcher() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(6));

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "SentinelAPI/1.0 (+https://github.com/sentinel-api)")
                .build();
    }

    @TimeLimiter(name = "pageFetcher")
    @CircuitBreaker(name = "pageFetcher")
    @Retry(name = "pageFetcher")
    public CompletableFuture<FetchedPage> fetchPage(String url, String cssSelector) {
        return fetchPage(url, cssSelector, false, 7);
    }

    @TimeLimiter(name = "pageFetcher")
    @CircuitBreaker(name = "pageFetcher")
    @Retry(name = "pageFetcher")
    public CompletableFuture<FetchedPage> fetchPage(
            String url,
            String cssSelector,
            boolean jobHunterMode,
            int maxAgeDays) {
        return CompletableFuture.supplyAsync(
                () -> doFetchAndParse(url, cssSelector, jobHunterMode, maxAgeDays),
                fetchExecutor);
    }

    private FetchedPage doFetchAndParse(
            String url,
            String cssSelector,
            boolean jobHunterMode,
            int maxAgeDays) {
        String rawBody = restClient.get()
                .uri(url)
                .retrieve()
                .body(String.class);

        if (rawBody == null || rawBody.isBlank()) {
            throw new IllegalStateException("Empty body received from " + url);
        }

        String extractedText = parseContent(rawBody, url, cssSelector, jobHunterMode, maxAgeDays);
        return new FetchedPage(url, rawBody, extractedText);
    }

    public String parseContent(
            String rawBody,
            String baseUrl,
            String cssSelector,
            boolean jobHunterMode,
            int maxAgeDays) {
        if (isRssOrAtomFeed(rawBody)) {
            return parseFeedWithFreshnessFilter(rawBody, baseUrl, maxAgeDays);
        }

        Document doc = Jsoup.parse(rawBody, baseUrl);
        doc.select("script, style, noscript").remove();

        if (jobHunterMode) {
            Element root = doc.body();
            if (cssSelector != null && !cssSelector.isBlank()) {
                Elements selected = doc.select(cssSelector);
                if (!selected.isEmpty()) {
                    return extractHtmlWithLinks(selected);
                }
            }
            return root != null ? extractHtmlWithLinks(new Elements(root)) : doc.text().trim();
        }

        if (cssSelector != null && !cssSelector.isBlank()) {
            Elements selected = doc.select(cssSelector);
            return (selected.isEmpty() ? doc.text() : selected.text()).trim();
        }
        return doc.text().trim();
    }

    private boolean isRssOrAtomFeed(String rawBody) {
        String head = rawBody.substring(0, Math.min(rawBody.length(), 400)).trim().toLowerCase();
        return head.startsWith("<?xml")
                || head.startsWith("<rss")
                || head.startsWith("<feed")
                || head.contains("<rss ")
                || head.contains("<feed ");
    }

    private String parseFeedWithFreshnessFilter(String rawXml, String baseUrl, int maxAgeDays) {
        Document xml = Jsoup.parse(rawXml, baseUrl, Parser.xmlParser());
        Elements entries = xml.select("item");
        boolean isAtom = false;
        if (entries.isEmpty()) {
            entries = xml.select("entry");
            isAtom = true;
        }

        int safeMaxDays = Math.max(1, maxAgeDays);
        Instant cutoff = Instant.now().minus(Duration.ofDays(safeMaxDays));
        List<String> freshItems = new ArrayList<>();

        for (Element entry : entries) {
            if (freshItems.size() >= MAX_FEED_ITEMS) {
                break;
            }

            String dateRaw = firstNonBlank(
                    entry.select("pubDate").text(),
                    entry.select("published").text(),
                    entry.select("updated").text(),
                    entry.select("dc|date").text()
            );

            Instant publishedAt = parseFeedDate(dateRaw);
            if (publishedAt != null && publishedAt.isBefore(cutoff)) {
                continue;
            }

            String title = cleanText(entry.select("title").text());
            if (title.isBlank()) {
                continue;
            }

            String link = extractEntryLink(entry, isAtom);
            String descRaw = firstNonBlank(
                    entry.select("description").text(),
                    entry.select("summary").text(),
                    entry.select("content").text()
            );
            String snippet = truncate(cleanText(Jsoup.parse(descRaw).text()), MAX_SNIPPET_CHARS);
            String dateDisplay = publishedAt != null
                    ? publishedAt.atOffset(ZoneOffset.UTC).toLocalDate().toString()
                    : "sin fecha";

            freshItems.add("[VACANTE] %s | Publicada: %s | URL: %s | Detalle: %s"
                    .formatted(title, dateDisplay, link, snippet));
        }

        if (freshItems.isEmpty()) {
            return "[SIN VACANTES RECIENTES EN LOS ULTIMOS " + safeMaxDays + " DIAS]";
        }
        return String.join("\n", freshItems);
    }

    private String extractHtmlWithLinks(Elements containers) {
        for (Element anchor : containers.select("a[href]")) {
            String href = anchor.absUrl("href");
            String text = anchor.text().trim();
            if (!href.isBlank() && href.startsWith("http") && text.length() >= 4 && !text.contains("http")) {
                anchor.text(text + " [URL: " + href + "]");
            }
        }
        return containers.text().trim();
    }

    private String extractEntryLink(Element entry, boolean isAtom) {
        if (isAtom) {
            Element alt = entry.selectFirst("link[rel=alternate][href]");
            if (alt != null && !alt.attr("href").isBlank()) {
                return alt.attr("href").trim();
            }
            Element anyLink = entry.selectFirst("link[href]");
            if (anyLink != null && !anyLink.attr("href").isBlank()) {
                return anyLink.attr("href").trim();
            }
        }
        String linkText = entry.select("link").text().trim();
        if (!linkText.isBlank()) {
            return linkText;
        }
        return entry.select("guid").text().trim();
    }

    public static Instant parseFeedDate(String rawDate) {
        if (rawDate == null || rawDate.isBlank()) {
            return null;
        }
        String cleaned = rawDate.trim();
        try {
            return ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return Instant.parse(cleaned);
        } catch (DateTimeParseException ignored) {
        }
        try {
            return OffsetDateTime.parse(cleaned).toInstant();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDate.parse(cleaned.substring(0, Math.min(10, cleaned.length())))
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static String cleanText(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars);
    }
}
