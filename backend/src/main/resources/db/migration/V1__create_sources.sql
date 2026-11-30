CREATE TABLE source_connection (
    id uuid PRIMARY KEY,
    name varchar(128) NOT NULL,
    engine varchar(16) NOT NULL,
    host varchar(253) NOT NULL,
    port integer NOT NULL CHECK (port BETWEEN 1 AND 65535),
    database_name varchar(128) NOT NULL,
    username varchar(128) NOT NULL,
    encrypted_password bytea NOT NULL,
    tls_enabled boolean NOT NULL,
    trust_server_certificate boolean NOT NULL,
    timeout_seconds integer NOT NULL CHECK (timeout_seconds BETWEEN 1 AND 60),
    created_at timestamptz NOT NULL,
    last_test_at timestamptz NOT NULL,
    last_test_message varchar(240) NOT NULL,
    status varchar(16) NOT NULL,
    version bigint NOT NULL
);
CREATE INDEX source_connection_status_idx ON source_connection (status);
