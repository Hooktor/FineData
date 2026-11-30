CREATE TABLE ingestion_job (
    id uuid PRIMARY KEY,
    idempotency_key varchar(128) UNIQUE,
    request_hash char(64) NOT NULL,
    request jsonb NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED')),
    stage varchar(16) NOT NULL,
    schema_name text,
    table_name text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    finished_at timestamptz,
    metrics jsonb NOT NULL,
    staged_result jsonb,
    result jsonb,
    error text,
    CHECK ((status = 'COMPLETED') = (result IS NOT NULL))
);
CREATE INDEX ingestion_job_queue ON ingestion_job (created_at, id) WHERE status = 'PENDING';
