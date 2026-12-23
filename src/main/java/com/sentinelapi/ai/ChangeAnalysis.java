package com.sentinelapi.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sentinelapi.model.Severity;
import java.util.Locale;

public record ChangeAnalysis(
        @JsonProperty("relevant") boolean relevant,
        @JsonProperty("severity") String severity,
        @JsonProperty("category") String category,
        @JsonProperty("summary") String summary,
        @JsonProperty("evidenceQuote") String evidenceQuote,
        @JsonProperty("targetUrl") String targetUrl
) {

    public ChangeAnalysis(boolean relevant, String severity, String category, String summary, String evidenceQuote) {
        this(relevant, severity, category, summary, evidenceQuote, null);
    }

    public Severity parsedSeverity() {
        if (severity == null || severity.isBlank()) {
            return Severity.MEDIUM;
        }
        try {
            return Severity.valueOf(severity.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return Severity.MEDIUM;
        }
    }
}
