package com.sentinelapi.service;

import com.sentinelapi.config.RedisCacheConfig;
import com.sentinelapi.model.dto.AlertDigestResponse;
import com.sentinelapi.model.dto.AlertResponse;
import com.sentinelapi.repository.AlertRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertService {

    private final AlertRepository alertRepository;

    public AlertService(AlertRepository alertRepository) {
        this.alertRepository = alertRepository;
    }

    @Transactional(readOnly = true)
    @Cacheable(value = RedisCacheConfig.ALERTS_DIGEST_CACHE, key = "#hours + '-' + #limit")
    public AlertDigestResponse getDigest(int hours, int limit) {
        int safeHours = Math.max(1, Math.min(hours, 168));
        int safeLimit = Math.max(1, Math.min(limit, 100));
        Instant since = Instant.now().minus(Duration.ofHours(safeHours));

        List<AlertResponse> alerts = alertRepository
                .findRecentWithSource(since, PageRequest.of(0, safeLimit))
                .stream()
                .map(AlertResponse::from)
                .toList();

        return new AlertDigestResponse(Instant.now(), safeHours, alerts.size(), alerts);
    }

    @CacheEvict(value = RedisCacheConfig.ALERTS_DIGEST_CACHE, allEntries = true)
    public void evictDigestCache() {
        // Invalidates cached digests whenever a new alert is persisted
    }
}
