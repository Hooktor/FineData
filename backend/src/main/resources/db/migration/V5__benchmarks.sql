ALTER TABLE catalog_dataset ADD COLUMN benchmark_metrics jsonb;
CREATE TABLE benchmark_campaign (
    id uuid PRIMARY KEY,
    request jsonb NOT NULL,
    environment jsonb NOT NULL,
    state text NOT NULL CHECK (state IN ('DRAFT','PENDING','RUNNING','COMPLETED','FAILED')),
    completed_runs integer NOT NULL DEFAULT 0 CHECK (completed_runs >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    finished_at timestamptz,
    error text
);
CREATE INDEX benchmark_campaign_queue ON benchmark_campaign (created_at,id) WHERE state='PENDING';
CREATE UNIQUE INDEX benchmark_single_active ON benchmark_campaign ((true)) WHERE state IN ('PENDING','RUNNING');

CREATE TABLE benchmark_run (
    campaign_id uuid NOT NULL REFERENCES benchmark_campaign(id),
    ordinal integer NOT NULL,
    scenario_index integer NOT NULL,
    repetition integer NOT NULL,
    warmup boolean NOT NULL,
    job_id uuid REFERENCES ingestion_job(id),
    state text NOT NULL CHECK (state IN ('RUNNING','COMPLETED','FAILED')),
    result jsonb,
    error text,
    PRIMARY KEY (campaign_id,ordinal)
);
