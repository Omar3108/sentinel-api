-- ============================================================================
-- V2__add_job_hunter_fields.sql - Soporte para Cazador de Vacantes (<= 7 días)
-- ============================================================================

ALTER TABLE sources
    ADD COLUMN filter_criteria TEXT,
    ADD COLUMN max_age_days INTEGER NOT NULL DEFAULT 7 CHECK (max_age_days >= 1 AND max_age_days <= 90);

ALTER TABLE alerts
    ADD COLUMN target_url VARCHAR(2048);
