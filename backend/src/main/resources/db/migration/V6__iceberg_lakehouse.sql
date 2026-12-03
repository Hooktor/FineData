CREATE TABLE iceberg_table (
    id uuid PRIMARY KEY,
    name text NOT NULL,
    partition_spec jsonb,
    source_job uuid REFERENCES ingestion_job(id),
    published_at timestamptz
);

CREATE TABLE iceberg_operation (
    id uuid PRIMARY KEY,
    table_id uuid NOT NULL REFERENCES iceberg_table(id),
    kind text NOT NULL CHECK (kind IN ('CREATE','APPEND','ADD_COLUMN')),
    payload jsonb NOT NULL,
    job_id uuid REFERENCES ingestion_job(id),
    state text NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING','RUNNING','COMPLETED','FAILED','UNCERTAIN')),
    attempted boolean NOT NULL DEFAULT false,
    baseline_snapshot bigint,
    snapshot_id bigint,
    staging_ms bigint,
    write_ms bigint,
    verification_ms bigint,
    error text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE UNIQUE INDEX iceberg_active_operation ON iceberg_operation(table_id)
    WHERE state IN ('PENDING','RUNNING','UNCERTAIN');
CREATE UNIQUE INDEX iceberg_distinct_job ON iceberg_operation(table_id,job_id)
    WHERE job_id IS NOT NULL;
CREATE INDEX iceberg_queue ON iceberg_operation(created_at,id) WHERE state='PENDING';
