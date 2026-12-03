\getenv reader_password P7_READER_PASSWORD
BEGIN;
CREATE SCHEMA demo;
CREATE ROLE finedata_reader LOGIN PASSWORD :'reader_password';
GRANT USAGE ON SCHEMA demo TO finedata_reader;
SET search_path = demo;

CREATE TABLE customer (
    customer_id bigint PRIMARY KEY, first_name text NOT NULL, last_name text NOT NULL,
    email text NOT NULL, city text, created_at timestamp(6) NOT NULL
);
CREATE TABLE invoice (
    invoice_id bigint PRIMARY KEY, customer_id bigint NOT NULL REFERENCES customer,
    invoice_date date NOT NULL, amount numeric(18,2) NOT NULL, status varchar(16) NOT NULL
);
CREATE TABLE payment (
    payment_id bigint PRIMARY KEY, invoice_id bigint NOT NULL REFERENCES invoice,
    payment_date date NOT NULL, amount numeric(18,2) NOT NULL, payment_method varchar(16) NOT NULL
);
INSERT INTO customer
SELECT n, 'Prénom ' || n, 'Client ' || n, 'user' || n || '@example.invalid',
       CASE n % 3 WHEN 0 THEN NULL WHEN 1 THEN '' ELSE 'Fès 東京' END,
       TIMESTAMP '2025-01-01 12:00:00.123456' + (n % 12) * INTERVAL '1 day'
FROM generate_series(1, :customer_count) AS n;
INSERT INTO invoice
SELECT n, (n - 1) % :customer_count + 1, DATE '2025-01-01' + (n % 90),
       n * 1.25 + .01, CASE WHEN n % 2 = 0 THEN 'PAID' ELSE 'OPEN' END
FROM generate_series(1, 2 * :customer_count) AS n;
INSERT INTO payment
SELECT invoice_id / 2, invoice_id, invoice_date + 1, amount, 'CARD'
FROM invoice WHERE invoice_id % 2 = 0;

CREATE TABLE "Mapping_Edge%" (
    edge_id int PRIMARY KEY, "Label%_Quoted" text, tiny_value smallint, integer_value int,
    signed_value bigint, exact_value numeric(38,9), real_value real, double_value double precision,
    flag boolean, day_value date, civil_value timestamp(6), instant_value timestamptz(6),
    uuid_value uuid, bytes_value bytea, complex_json jsonb, complex_array int[]
);
INSERT INTO "Mapping_Edge%" VALUES
    (1, 'Été, 東京', -32768, 2147483647, -9223372036854775808, 12345678901234567890123456789.123456789,
     1.25, -3.5, true, '1900-01-01', '2025-02-10 12:45:00.123456', '2025-02-10 12:45:00.123456+05:30',
     '12345678-1234-5678-9abc-123456789abc', decode('00ff7f','hex'), '{"kind":"edge"}', ARRAY[1,2]),
    (2, '', 32767, -2147483648, 9223372036854775807, -0.000000001,
     -0.5, 2.0, false, '2000-02-29', '2000-02-29 00:00:00', '2000-02-29 00:00:00+00',
     NULL, decode('','hex'), NULL, NULL),
    (3, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL);
GRANT SELECT ON ALL TABLES IN SCHEMA demo TO finedata_reader;
COMMIT;
