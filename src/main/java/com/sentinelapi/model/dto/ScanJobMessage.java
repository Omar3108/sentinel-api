package com.sentinelapi.model.dto;

import java.time.Instant;
import java.util.UUID;

public record ScanJobMessage(
        UUID jobId,
        UUID sourceId,
        String trigger,
        Instant queuedAt
) {
}
