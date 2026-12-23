package com.sentinelapi.ai;

import com.sentinelapi.model.Alert;
import com.sentinelapi.model.Severity;
import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.Source;
import com.sentinelapi.repository.AlertRepository;
import com.sentinelapi.service.AlertService;
import com.sentinelapi.service.SnapshotChangeProcessor;
import com.sentinelapi.service.TelegramNotificationService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AiSnapshotChangeProcessor implements SnapshotChangeProcessor {

    private static final Logger log = LoggerFactory.getLogger(AiSnapshotChangeProcessor.class);

    private final ChangeAnalyzer changeAnalyzer;
    private final AlertRepository alertRepository;
    private final AlertService alertService;
    private final AlertVectorStoreService vectorStoreService;
    private final TelegramNotificationService telegramNotificationService;
    private final Counter guardrailBlockedCounter;
    private final boolean aiEnabled;

    public AiSnapshotChangeProcessor(
            ChangeAnalyzer changeAnalyzer,
            AlertRepository alertRepository,
            AlertService alertService,
            AlertVectorStoreService vectorStoreService,
            TelegramNotificationService telegramNotificationService,
            MeterRegistry meterRegistry,
            @Value("${sentinel.ai.enabled:true}") boolean aiEnabled) {
        this.changeAnalyzer = changeAnalyzer;
        this.alertRepository = alertRepository;
        this.alertService = alertService;
        this.vectorStoreService = vectorStoreService;
        this.telegramNotificationService = telegramNotificationService;
        this.guardrailBlockedCounter = Counter.builder("sentinel.ai.guardrail.blocked")
                .description("Alerts blocked because evidenceQuote did not match actual snapshot text")
                .register(meterRegistry);
        this.aiEnabled = aiEnabled;
    }

    @Override
    public void onContentChanged(Source source, Snapshot previousSnapshot, Snapshot currentSnapshot) {
        if (!aiEnabled) {
            log.debug("AI analysis disabled; skipping snapshotId={}", currentSnapshot.getId());
            return;
        }

        if (source.isJobHunterMode()) {
            processJobHunterComparison(source, previousSnapshot, currentSnapshot);
            return;
        }

        if (previousSnapshot == null) {
            log.info("Baseline snapshot recorded for sourceId={} snapshotId={}; waiting for subsequent changes",
                    source.getId(), currentSnapshot.getId());
            return;
        }

        processComparison(source, previousSnapshot, currentSnapshot);
    }

    public List<Alert> processJobHunterComparison(Source source, Snapshot previousSnapshot, Snapshot currentSnapshot) {
        int maxAgeDays = source.getMaxAgeDays() != null ? source.getMaxAgeDays() : 7;
        String previousText = previousSnapshot != null
                ? previousSnapshot.getExtractedText()
                : "(Primera revisión: no hay snapshot previo; evalúa las vacantes recientes de los últimos " + maxAgeDays + " días)";

        List<ChangeAnalysis> matches = changeAnalyzer.analyzeJobMatches(
                source.getName(),
                source.getFilterCriteria(),
                maxAgeDays,
                LocalDate.now(ZoneOffset.UTC),
                previousText,
                currentSnapshot.getExtractedText());

        List<Alert> createdAlerts = new ArrayList<>();
        for (ChangeAnalysis match : matches) {
            Alert saved = validateAndPersistAlert(source, currentSnapshot, match, "JOB_MATCH");
            if (saved != null) {
                createdAlerts.add(saved);
            }
        }
        return createdAlerts;
    }

    public Alert processComparison(Source source, Snapshot previousSnapshot, Snapshot currentSnapshot) {
        ChangeAnalysis analysis = changeAnalyzer.analyze(
                source.getName(),
                previousSnapshot.getExtractedText(),
                currentSnapshot.getExtractedText());

        return validateAndPersistAlert(source, currentSnapshot, analysis, "OTHER");
    }

    private Alert validateAndPersistAlert(
            Source source,
            Snapshot currentSnapshot,
            ChangeAnalysis analysis,
            String defaultCategory) {
        if (analysis == null || !analysis.relevant()) {
            log.info("Change classified as irrelevant/noise for sourceId={} snapshotId={}",
                    source.getId(), currentSnapshot.getId());
            return null;
        }

        if (!AiGuardrails.isEvidenceVerified(analysis.evidenceQuote(), currentSnapshot.getExtractedText())) {
            guardrailBlockedCounter.increment();
            log.warn("GUARDRAIL BLOCKED unverified evidenceQuote='{}' for sourceId={} snapshotId={}",
                    analysis.evidenceQuote(), source.getId(), currentSnapshot.getId());
            return null;
        }

        Severity severity = analysis.parsedSeverity();
        String category = (analysis.category() != null && !analysis.category().isBlank())
                ? analysis.category().trim().toUpperCase()
                : defaultCategory;

        String targetUrl = (analysis.targetUrl() != null && analysis.targetUrl().startsWith("http"))
                ? analysis.targetUrl()
                : source.getUrl();

        Alert alert = new Alert(
                source,
                currentSnapshot,
                severity,
                category,
                analysis.summary(),
                analysis.evidenceQuote(),
                targetUrl);

        Alert saved = alertRepository.save(alert);
        vectorStoreService.indexAlertEmbedding(saved);
        alertService.evictDigestCache();

        boolean notified = telegramNotificationService.sendAlert(saved);
        if (notified) {
            saved.setNotified(true);
            saved = alertRepository.save(saved);
        }

        log.info("Created verified AI alert alertId={} sourceId={} category={} severity={} targetUrl={} notified={}",
                saved.getId(), source.getId(), saved.getCategory(), saved.getSeverity(), saved.getTargetUrl(), saved.isNotified());
        return saved;
    }
}
