package com.sentinelapi.model.dto;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

public record AlertDigestResponse(
        Instant generatedAt,
        int windowHours,
        int totalAlerts,
        List<AlertResponse> alerts
) implements Serializable {
}
