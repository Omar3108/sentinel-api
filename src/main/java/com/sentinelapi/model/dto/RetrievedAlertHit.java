package com.sentinelapi.model.dto;

import com.sentinelapi.model.Severity;
import java.time.Instant;
import java.util.UUID;

public record RetrievedAlertHit(
        UUID alertId,
        String sourceName,
        String sourceUrl,
        Severity severity,
        String category,
        String summary,
        String evidenceQuote,
        double score,
        Instant createdAt
) {
}
