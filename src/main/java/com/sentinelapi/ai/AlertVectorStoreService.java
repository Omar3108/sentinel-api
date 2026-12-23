package com.sentinelapi.ai;

import com.sentinelapi.model.Alert;
import com.sentinelapi.model.Severity;
import com.sentinelapi.model.dto.RetrievedAlertHit;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AlertVectorStoreService {

    private static final Logger log = LoggerFactory.getLogger(AlertVectorStoreService.class);
    private static final int EXPECTED_DIMENSIONS = 768;

    private final EmbeddingModel embeddingModel;
    private final JdbcClient jdbcClient;

    public AlertVectorStoreService(EmbeddingModel embeddingModel, JdbcClient jdbcClient) {
        this.embeddingModel = embeddingModel;
        this.jdbcClient = jdbcClient;
    }

    public void indexAlertEmbedding(Alert alert) {
        String document = "%s | %s | %s | %s".formatted(
                alert.getSource().getName(),
                alert.getCategory(),
                alert.getSummary(),
                alert.getEvidenceQuote());

        float[] vector = embedSafely(document);
        if (vector == null || vector.length != EXPECTED_DIMENSIONS) {
            log.warn("Skipping vector indexing for alertId={} (embedding unavailable or wrong dimension)", alert.getId());
            return;
        }
        storeVector(alert.getId(), vector);
    }

    public void storeVector(UUID alertId, float[] vector) {
        String pgVectorLiteral = toPgVectorLiteral(vector);
        jdbcClient.sql("UPDATE alerts SET embedding = CAST(:vec AS vector) WHERE id = :id")
                .param("vec", pgVectorLiteral)
                .param("id", alertId)
                .update();
    }

    public List<RetrievedAlertHit> searchHybrid(String query, int topK) {
        int safeTopK = Math.max(1, Math.min(topK, 20));
        float[] queryVector = embedSafely(query);

        if (queryVector != null && queryVector.length == EXPECTED_DIMENSIONS) {
            return searchWithVectorAndLexical(query, toPgVectorLiteral(queryVector), safeTopK);
        }
        return searchLexicalOnly(query, safeTopK);
    }

    public List<RetrievedAlertHit> searchWithVectorAndLexical(String query, String pgVectorLiteral, int topK) {
        String sql = """
                SELECT
                    a.id AS alert_id,
                    s.name AS source_name,
                    s.url AS source_url,
                    a.severity,
                    a.category,
                    a.summary,
                    a.evidence_quote,
                    a.created_at,
                    (
                        COALESCE(CASE WHEN a.embedding IS NOT NULL
                            THEN 0.75 * (1.0 - (a.embedding <=> CAST(:queryVec AS vector)))
                            ELSE 0.0 END, 0.0)
                        +
                        0.25 * LEAST(1.0, ts_rank_cd(
                            to_tsvector('simple', coalesce(a.summary, '') || ' ' || coalesce(a.evidence_quote, '')),
                            plainto_tsquery('simple', :query)
                        ))
                    ) AS hybrid_score
                FROM alerts a
                JOIN sources s ON s.id = a.source_id
                ORDER BY hybrid_score DESC, a.created_at DESC
                LIMIT :limit
                """;

        return jdbcClient.sql(sql)
                .param("queryVec", pgVectorLiteral)
                .param("query", query)
                .param("limit", topK)
                .query((rs, rowNum) -> new RetrievedAlertHit(
                        rs.getObject("alert_id", UUID.class),
                        rs.getString("source_name"),
                        rs.getString("source_url"),
                        Severity.valueOf(rs.getString("severity")),
                        rs.getString("category"),
                        rs.getString("summary"),
                        rs.getString("evidence_quote"),
                        rs.getDouble("hybrid_score"),
                        rs.getObject("created_at", Timestamp.class).toInstant()
                ))
                .list();
    }

    private List<RetrievedAlertHit> searchLexicalOnly(String query, int topK) {
        String sql = """
                SELECT
                    a.id AS alert_id,
                    s.name AS source_name,
                    s.url AS source_url,
                    a.severity,
                    a.category,
                    a.summary,
                    a.evidence_quote,
                    a.created_at,
                    ts_rank_cd(
                        to_tsvector('simple', coalesce(a.summary, '') || ' ' || coalesce(a.evidence_quote, '')),
                        plainto_tsquery('simple', :query)
                    ) AS hybrid_score
                FROM alerts a
                JOIN sources s ON s.id = a.source_id
                ORDER BY hybrid_score DESC, a.created_at DESC
                LIMIT :limit
                """;

        return jdbcClient.sql(sql)
                .param("query", query)
                .param("limit", topK)
                .query((rs, rowNum) -> new RetrievedAlertHit(
                        rs.getObject("alert_id", UUID.class),
                        rs.getString("source_name"),
                        rs.getString("source_url"),
                        Severity.valueOf(rs.getString("severity")),
                        rs.getString("category"),
                        rs.getString("summary"),
                        rs.getString("evidence_quote"),
                        rs.getDouble("hybrid_score"),
                        rs.getObject("created_at", Timestamp.class).toInstant()
                ))
                .list();
    }

    private float[] embedSafely(String text) {
        try {
            return embeddingModel.embed(text);
        } catch (Exception ex) {
            log.warn("Embedding generation failed, falling back smoothly: {}", ex.getMessage());
            return null;
        }
    }

    public static String toPgVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 9 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.6f", vector[i]));
        }
        sb.append(']');
        return sb.toString();
    }
}
