package com.sentinelapi.model.dto;

public record FetchedPage(
        String url,
        String rawHtml,
        String extractedText
) {
}
