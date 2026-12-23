package com.sentinelapi.worker;

import com.sentinelapi.model.Source;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.ScanDispatchService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "sentinel.scanner.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledScanProducer {

    private static final Logger log = LoggerFactory.getLogger(ScheduledScanProducer.class);

    private final SourceRepository sourceRepository;
    private final ScanDispatchService scanDispatchService;

    public ScheduledScanProducer(SourceRepository sourceRepository, ScanDispatchService scanDispatchService) {
        this.sourceRepository = sourceRepository;
        this.scanDispatchService = scanDispatchService;
    }

    @Scheduled(fixedDelayString = "${sentinel.scanner.poll-interval-ms:60000}", initialDelayString = "${sentinel.scanner.initial-delay-ms:30000}")
    public void enqueueDueSources() {
        Instant now = Instant.now();
        List<Source> activeSources = sourceRepository.findByActiveTrueOrderByLastCheckedAtAsc();

        for (Source source : activeSources) {
            boolean isDue = source.getLastCheckedAt() == null
                    || Duration.between(source.getLastCheckedAt(), now).toMinutes() >= source.getCheckIntervalMinutes();
            if (isDue) {
                log.debug("Source due for scheduled scan sourceId={} url={}", source.getId(), source.getUrl());
                scanDispatchService.enqueueScan(source.getId(), "SCHEDULED");
            }
        }
    }
}
