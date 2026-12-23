package com.sentinelapi.worker;

import com.sentinelapi.config.RabbitConfig;
import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.Source;
import com.sentinelapi.model.dto.FetchedPage;
import com.sentinelapi.model.dto.ScanJobMessage;
import com.sentinelapi.repository.SnapshotRepository;
import com.sentinelapi.repository.SourceRepository;
import com.sentinelapi.service.HashUtils;
import com.sentinelapi.service.SnapshotChangeProcessor;
import com.sentinelapi.service.SnapshotStorageService;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class ScanJobWorker {

    private static final Logger log = LoggerFactory.getLogger(ScanJobWorker.class);

    private final SourceRepository sourceRepository;
    private final SnapshotRepository snapshotRepository;
    private final WebPageFetcher webPageFetcher;
    private final SnapshotStorageService snapshotStorageService;
    private final ObjectProvider<SnapshotChangeProcessor> changeProcessors;

    public ScanJobWorker(
            SourceRepository sourceRepository,
            SnapshotRepository snapshotRepository,
            WebPageFetcher webPageFetcher,
            SnapshotStorageService snapshotStorageService,
            ObjectProvider<SnapshotChangeProcessor> changeProcessors) {
        this.sourceRepository = sourceRepository;
        this.snapshotRepository = snapshotRepository;
        this.webPageFetcher = webPageFetcher;
        this.snapshotStorageService = snapshotStorageService;
        this.changeProcessors = changeProcessors;
    }

    @RabbitListener(queues = RabbitConfig.SCAN_JOBS_QUEUE)
    public void processScanJob(ScanJobMessage message) {
        log.info("Consuming scan job jobId={} sourceId={} trigger={}",
                message.jobId(), message.sourceId(), message.trigger());

        Optional<Source> sourceOpt = sourceRepository.findById(message.sourceId());
        if (sourceOpt.isEmpty()) {
            log.warn("Source not found (possibly deleted), skipping jobId={} sourceId={}",
                    message.jobId(), message.sourceId());
            return;
        }

        Source source = sourceOpt.get();
        FetchedPage page;
        try {
            int maxAgeDays = source.getMaxAgeDays() != null ? source.getMaxAgeDays() : 7;
            page = webPageFetcher.fetchPage(
                    source.getUrl(),
                    source.getCssSelector(),
                    source.isJobHunterMode(),
                    maxAgeDays).join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.error("Failed to fetch sourceId={} url={} cause={}; routing jobId={} to DLQ",
                    source.getId(), source.getUrl(), cause.toString(), message.jobId());
            throw new AmqpRejectAndDontRequeueException("External page fetch failed for " + source.getUrl(), cause);
        } catch (Exception ex) {
            log.error("Unexpected failure fetching sourceId={} url={}; routing jobId={} to DLQ",
                    source.getId(), source.getUrl(), message.jobId(), ex);
            throw new AmqpRejectAndDontRequeueException("External page fetch failed for " + source.getUrl(), ex);
        }

        String contentHash = HashUtils.sha256Hex(page.extractedText());
        Instant now = Instant.now();

        if (contentHash.equals(source.getLastHash())) {
            source.setLastCheckedAt(now);
            sourceRepository.save(source);
            log.info("Idempotent skip: unchanged SHA-256 hash={} for sourceId={}", contentHash, source.getId());
            return;
        }

        Snapshot previousSnapshot = snapshotRepository
                .findFirstBySourceIdOrderByCreatedAtDesc(source.getId())
                .orElse(null);

        String s3Key = snapshotStorageService.uploadRawHtml(source.getId(), contentHash, page.rawHtml());
        Snapshot savedSnapshot = snapshotRepository.save(
                new Snapshot(source, contentHash, s3Key, page.extractedText()));

        source.setLastHash(contentHash);
        source.setLastCheckedAt(now);
        sourceRepository.save(source);

        log.info("Persisted new snapshot snapshotId={} sourceId={} hash={} s3Key={}",
                savedSnapshot.getId(), source.getId(), contentHash, s3Key);

        changeProcessors.orderedStream().forEach(processor -> {
            try {
                processor.onContentChanged(source, previousSnapshot, savedSnapshot);
            } catch (Exception ex) {
                log.error("Change processor {} failed for snapshotId={}",
                        processor.getClass().getSimpleName(), savedSnapshot.getId(), ex);
            }
        });
    }
}
