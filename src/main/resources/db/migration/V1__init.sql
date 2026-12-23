-- ============================================================================
-- V1__init.sql - Esquema base de SentinelAPI + pgvector + Índices compuestos
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector;

-- 1. Fuentes monitoreadas
CREATE TABLE sources (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(150) NOT NULL,
    url VARCHAR(2048) NOT NULL UNIQUE,
    css_selector VARCHAR(255),
    check_interval_minutes INTEGER NOT NULL DEFAULT 60 CHECK (check_interval_minutes >= 1),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    last_hash VARCHAR(64),
    last_checked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. Snapshots históricos (metadatos + referencia S3/MinIO)
CREATE TABLE snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id UUID NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    content_hash VARCHAR(64) NOT NULL,
    s3_key VARCHAR(512) NOT NULL,
    extracted_text TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. Alertas filtradas por IA + vector embedding para RAG (768 dims)
CREATE TABLE alerts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id UUID NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
    snapshot_id UUID NOT NULL REFERENCES snapshots(id) ON DELETE CASCADE,
    severity VARCHAR(20) NOT NULL,
    category VARCHAR(60) NOT NULL,
    summary TEXT NOT NULL,
    evidence_quote TEXT NOT NULL,
    notified BOOLEAN NOT NULL DEFAULT FALSE,
    embedding vector(768),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Índices compuestos para consultas críticas (evitan Seq Scan)
CREATE INDEX idx_sources_active_next_check
    ON sources (active, last_checked_at);

CREATE INDEX idx_snapshots_source_created
    ON snapshots (source_id, created_at DESC);

CREATE INDEX idx_alerts_created_severity
    ON alerts (created_at DESC, severity);

CREATE INDEX idx_alerts_source_created
    ON alerts (source_id, created_at DESC);

-- Índices para Búsqueda Híbrida / RAG (Fase 4: Full-Text GIN + Vector HNSW)
CREATE INDEX idx_alerts_fts_gin
    ON alerts USING GIN (to_tsvector('simple', coalesce(summary, '') || ' ' || coalesce(evidence_quote, '')));

CREATE INDEX idx_alerts_embedding_hnsw
    ON alerts USING hnsw (embedding vector_cosine_ops);
