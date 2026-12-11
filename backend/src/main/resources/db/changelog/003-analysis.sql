-- liquibase formatted sql
-- changeset kyrsach4:003-analysis
CREATE TABLE analysis_jobs (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_id uuid NOT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
    source_name varchar(120) NOT NULL,
    platform varchar(10) NOT NULL,
    dataset_kind varchar(10) NOT NULL,
    partial boolean NOT NULL,
    status varchar(12) NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
    period_from timestamptz,
    period_to timestamptz,
    max_clusters integer NOT NULL CHECK (max_clusters BETWEEN 2 AND 8),
    consent_at timestamptz NOT NULL,
    input_json jsonb NOT NULL,
    created_at timestamptz NOT NULL,
    started_at timestamptz,
    finished_at timestamptz,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    next_attempt_at timestamptz NOT NULL,
    lease_id uuid,
    lease_until timestamptz,
    error varchar(300),
    CHECK (period_from IS NULL OR period_to IS NULL OR period_from < period_to),
    CHECK ((status = 'RUNNING') = (lease_id IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE INDEX ix_analysis_jobs_owner_created ON analysis_jobs(user_id, created_at DESC, id DESC);
CREATE INDEX ix_analysis_jobs_recovery ON analysis_jobs(status, lease_until);
CREATE TABLE analysis_results (
    job_id uuid PRIMARY KEY REFERENCES analysis_jobs(id) ON DELETE CASCADE,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE TABLE outbox_events (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL UNIQUE REFERENCES analysis_jobs(id) ON DELETE CASCADE,
    generation bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    published_at timestamptz,
    publication_attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error varchar(100)
);
CREATE INDEX ix_outbox_pending ON outbox_events(next_attempt_at) WHERE published_at IS NULL;
