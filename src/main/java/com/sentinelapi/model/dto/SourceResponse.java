package com.sentinelapi.model.dto;

import com.sentinelapi.model.Source;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

public record SourceResponse(
        UUID id,
        String name,
        String url,
        String cssSelector,
        Integer checkIntervalMinutes,
        String filterCriteria,
        Integer maxAgeDays,
        boolean active,
        String lastHash,
        Instant lastCheckedAt,
        Instant createdAt
) implements Serializable {

    public static SourceResponse from(Source source) {
        return new SourceResponse(
                source.getId(),
                source.getName(),
                source.getUrl(),
                source.getCssSelector(),
                source.getCheckIntervalMinutes(),
                source.getFilterCriteria(),
                source.getMaxAgeDays(),
                source.isActive(),
                source.getLastHash(),
                source.getLastCheckedAt(),
                source.getCreatedAt()
        );
    }
}
