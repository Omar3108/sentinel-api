package com.sentinelapi.model.dto;

import com.sentinelapi.model.Alert;
import com.sentinelapi.model.Severity;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

public record AlertResponse(
        UUID id,
        UUID sourceId,
        String sourceName,
        String sourceUrl,
        String targetUrl,
        Severity severity,
        String category,
        String summary,
        String evidenceQuote,
        boolean notified,
        Instant createdAt
) implements Serializable {

    public static AlertResponse from(Alert alert) {
        return new AlertResponse(
                alert.getId(),
                alert.getSource().getId(),
                alert.getSource().getName(),
                alert.getSource().getUrl(),
                alert.getTargetUrl() != null ? alert.getTargetUrl() : alert.getSource().getUrl(),
                alert.getSeverity(),
                alert.getCategory(),
                alert.getSummary(),
                alert.getEvidenceQuote(),
                alert.isNotified(),
                alert.getCreatedAt()
        );
    }
}
