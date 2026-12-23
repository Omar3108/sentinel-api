package com.sentinelapi.service;

import com.sentinelapi.config.RabbitConfig;
import com.sentinelapi.model.Source;
import com.sentinelapi.model.dto.ScanJobMessage;
import com.sentinelapi.model.dto.ScanJobResponse;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

@Service
public class ScanDispatchService {

    private static final Logger log = LoggerFactory.getLogger(ScanDispatchService.class);

    private final SourceService sourceService;
    private final RabbitTemplate rabbitTemplate;

    public ScanDispatchService(SourceService sourceService, RabbitTemplate rabbitTemplate) {
        this.sourceService = sourceService;
        this.rabbitTemplate = rabbitTemplate;
    }

    public ScanJobResponse enqueueScan(UUID sourceId) {
        return enqueueScan(sourceId, "MANUAL");
    }

    public ScanJobResponse enqueueScan(UUID sourceId, String trigger) {
        Source source = sourceService.getEntityOrThrow(sourceId);
        UUID jobId = UUID.randomUUID();
        Instant now = Instant.now();

        ScanJobMessage message = new ScanJobMessage(jobId, source.getId(), trigger, now);
        rabbitTemplate.convertAndSend(RabbitConfig.SCAN_EXCHANGE, RabbitConfig.SCAN_ROUTING_KEY, message);
        log.info("Published scan job jobId={} sourceId={} trigger={}", jobId, source.getId(), trigger);

        return new ScanJobResponse(jobId, source.getId(), "QUEUED", now);
    }
}
