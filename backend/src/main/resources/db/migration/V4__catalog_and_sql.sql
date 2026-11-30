CREATE TABLE catalog_dataset (
    id uuid PRIMARY KEY REFERENCES ingestion_job(id),
    state varchar(16) NOT NULL CHECK (state IN ('PENDING','PUBLISHING','PUBLISHED','FAILED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    sql_location text,
    error text
);
CREATE INDEX catalog_dataset_queue ON catalog_dataset (created_at, id) WHERE state = 'PENDING';

CREATE FUNCTION enqueue_catalog_dataset() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'COMPLETED' AND OLD.status <> 'COMPLETED' THEN
        INSERT INTO catalog_dataset (id,state) VALUES (NEW.id,'PENDING') ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ingestion_catalog_publication
    AFTER UPDATE OF status ON ingestion_job
    FOR EACH ROW EXECUTE FUNCTION enqueue_catalog_dataset();

CREATE TABLE explorer_query (
    id uuid PRIMARY KEY,
    sql_text text NOT NULL,
    state varchar(16) NOT NULL CHECK (state IN ('RUNNING','COMPLETED','FAILED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    duration_ms bigint,
    trino_query_id text,
    row_count integer,
    error text,
    result jsonb
);
