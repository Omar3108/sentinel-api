package com.sentinelapi.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentinelapi.AbstractIntegrationTest;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;

class AiEvalSuiteTest extends AbstractIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AiEvalSuiteTest.class);

    public record EvalCase(
            String id,
            String sourceName,
            String previousText,
            String currentText,
            boolean expectedRelevant
    ) {
    }

    @Autowired
    private ChangeAnalyzer changeAnalyzer;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${spring.ai.openai.api-key:}")
    private String configuredApiKey;

    @Test
    void shouldAchieveOver90PercentPrecisionAndRecallAcross20EvalCases() throws Exception {
        boolean hasRealKey = configuredApiKey != null
                && !configuredApiKey.isBlank()
                && !"dummy-local-key".equals(configuredApiKey);

        Assumptions.assumeTrue(hasRealKey,
                "Skipping live LLM evals because GEMINI_API_KEY / GROQ_API_KEY is not configured");

        List<EvalCase> dataset;
        try (InputStream is = new ClassPathResource("evals-dataset.json").getInputStream()) {
            dataset = objectMapper.readValue(is, new TypeReference<>() {});
        }
        assertThat(dataset).hasSize(20);

        int tp = 0;
        int fp = 0;
        int tn = 0;
        int fn = 0;

        for (EvalCase evalCase : dataset) {
            ChangeAnalysis analysis = changeAnalyzer.analyze(
                    evalCase.sourceName(),
                    evalCase.previousText(),
                    evalCase.currentText()
            );

            // Apply the exact same deterministic evidence guardrail used in production
            boolean predictedRelevant = analysis.relevant()
                    && AiGuardrails.isEvidenceVerified(analysis.evidenceQuote(), evalCase.currentText());

            if (evalCase.expectedRelevant() && predictedRelevant) {
                tp++;
            } else if (!evalCase.expectedRelevant() && predictedRelevant) {
                fp++;
                log.warn("EVAL FALSE POSITIVE case={} quote='{}' summary='{}'",
                        evalCase.id(), analysis.evidenceQuote(), analysis.summary());
            } else if (!evalCase.expectedRelevant() && !predictedRelevant) {
                tn++;
            } else {
                fn++;
                log.warn("EVAL FALSE NEGATIVE case={} rawRelevant={} quote='{}' summary='{}'",
                        evalCase.id(), analysis.relevant(), analysis.evidenceQuote(), analysis.summary());
            }

            // Gentle pacing to respect free-tier RPM limits
            Thread.sleep(450);
        }

        double precision = (tp + fp) == 0 ? 0.0 : (double) tp / (tp + fp);
        double recall = (tp + fn) == 0 ? 0.0 : (double) tp / (tp + fn);
        double accuracy = (double) (tp + tn) / dataset.size();

        log.info("AI EVAL RESULTS (n={}): TP={} FP={} TN={} FN={} | Precision={} Recall={} Accuracy={}",
                dataset.size(), tp, fp, tn, fn,
                String.format("%.2f%%", precision * 100),
                String.format("%.2f%%", recall * 100),
                String.format("%.2f%%", accuracy * 100));

        assertThat(precision)
                .as("AI Eval Precision must exceed 90%% (TP=%d, FP=%d)", tp, fp)
                .isGreaterThanOrEqualTo(0.90);
        assertThat(recall)
                .as("AI Eval Recall must exceed 90%% (TP=%d, FN=%d)", tp, fn)
                .isGreaterThanOrEqualTo(0.90);
    }
}
