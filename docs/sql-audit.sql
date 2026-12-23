-- ============================================================================
-- SentinelAPI - Auditoría de Rendimiento SQL (Paso 1.5)
-- Inserta 5,000 registros sintéticos dentro de una transacción con ROLLBACK
-- para verificar que PostgreSQL utiliza Index Scan (y no Seq Scan ni N+1).
-- ============================================================================

BEGIN;

INSERT INTO sources (id, name, url, check_interval_minutes, active, last_checked_at)
SELECT
    gen_random_uuid(),
    'Source ' || g,
    'https://audit.example.com/page-' || g,
    60,
    (g % 5 <> 0),
    NOW() - (g || ' minutes')::interval
FROM generate_series(1, 500) AS g;

WITH sample_source AS (
    SELECT id FROM sources WHERE url = 'https://audit.example.com/page-1' LIMIT 1
)
INSERT INTO snapshots (id, source_id, content_hash, s3_key, extracted_text, created_at)
SELECT
    gen_random_uuid(),
    sample_source.id,
    md5(g::text) || md5((g * 2)::text),
    'snapshots/test/' || g || '.html',
    'Sample extracted text ' || g,
    NOW() - (g || ' minutes')::interval
FROM sample_source, generate_series(1, 2500) AS g;

WITH sample_data AS (
    SELECT s.id AS source_id, sn.id AS snapshot_id
    FROM sources s
    JOIN snapshots sn ON sn.source_id = s.id
    WHERE s.url = 'https://audit.example.com/page-1'
    LIMIT 1
)
INSERT INTO alerts (id, source_id, snapshot_id, severity, category, summary, evidence_quote, created_at)
SELECT
    gen_random_uuid(),
    sample_data.source_id,
    sample_data.snapshot_id,
    CASE WHEN g % 10 = 0 THEN 'CRITICAL' WHEN g % 3 = 0 THEN 'HIGH' ELSE 'MEDIUM' END,
    'PRICING',
    'Cambio detectado en plan enterprise #' || g,
    'New price $' || g || '/month',
    NOW() - (g || ' hours')::interval
FROM sample_data, generate_series(1, 5000) AS g;

ANALYZE sources;
ANALYZE snapshots;
ANALYZE alerts;

-- Consulta 1: Digest de alertas recientes con JOIN a sources (0 N+1, Index Scan en idx_alerts_created_severity)
EXPLAIN (ANALYZE, BUFFERS)
SELECT a.id, a.severity, a.category, a.summary, s.name, s.url
FROM alerts a
JOIN sources s ON s.id = a.source_id
WHERE a.created_at >= NOW() - INTERVAL '24 hours'
ORDER BY a.created_at DESC
LIMIT 20;

-- Consulta 2: Último snapshot de una fuente (Index Scan en idx_snapshots_source_created)
EXPLAIN (ANALYZE, BUFFERS)
SELECT sn.id, sn.content_hash, sn.s3_key, sn.created_at
FROM snapshots sn
WHERE sn.source_id = (SELECT id FROM sources WHERE url = 'https://audit.example.com/page-1')
ORDER BY sn.created_at DESC
LIMIT 1;

ROLLBACK;
