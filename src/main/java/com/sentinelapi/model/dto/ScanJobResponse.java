package com.sentinelapi.model.dto;

import java.time.Instant;
import java.util.UUID;

public record ScanJobResponse(
        UUID jobId,
        UUID sourceId,
        String status,
        Instant queuedAt
) {
}
