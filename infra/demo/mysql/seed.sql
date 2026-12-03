SET SESSION cte_max_recursion_depth = 1000001;
CREATE TABLE customer (
    customer_id bigint PRIMARY KEY, first_name varchar(128) NOT NULL, last_name varchar(128) NOT NULL,
    email varchar(255) NOT NULL, city varchar(128), created_at datetime(6) NOT NULL
) CHARACTER SET utf8mb4;
CREATE TABLE invoice (
    invoice_id bigint PRIMARY KEY, customer_id bigint NOT NULL, invoice_date date NOT NULL,
    amount decimal(18,2) NOT NULL, status varchar(16) NOT NULL,
    FOREIGN KEY (customer_id) REFERENCES customer(customer_id)
) CHARACTER SET utf8mb4;
CREATE TABLE payment (
    payment_id bigint PRIMARY KEY, invoice_id bigint NOT NULL, payment_date date NOT NULL,
    amount decimal(18,2) NOT NULL, payment_method varchar(16) NOT NULL,
    FOREIGN KEY (invoice_id) REFERENCES invoice(invoice_id)
) CHARACTER SET utf8mb4;
INSERT INTO customer
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < @customer_count)
SELECT n, CONCAT('Prénom ', n), CONCAT('Client ', n), CONCAT('user', n, '@example.invalid'),
       CASE n % 3 WHEN 0 THEN NULL WHEN 1 THEN '' ELSE 'Fès 東京' END,
       DATE_ADD('2025-01-01 12:00:00.123456', INTERVAL (n % 12) DAY)
FROM seq;
INSERT INTO invoice
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 2 * @customer_count)
SELECT n, (n - 1) % @customer_count + 1, DATE_ADD('2025-01-01', INTERVAL (n % 90) DAY),
       n * 1.25 + .01, CASE WHEN n % 2 = 0 THEN 'PAID' ELSE 'OPEN' END
FROM seq;
INSERT INTO payment
SELECT invoice_id DIV 2, invoice_id, DATE_ADD(invoice_date, INTERVAL 1 DAY), amount, 'CARD'
FROM invoice WHERE invoice_id % 2 = 0;

CREATE TABLE `Mapping_Edge%` (
    edge_id int PRIMARY KEY, `Label%_Quoted` text, tiny_value tinyint, small_value smallint unsigned,
    unsigned_value int unsigned, huge_value bigint unsigned, signed_value bigint, exact_value decimal(38,9),
    real_value float, double_value double, tiny_flag boolean, bit_flag bit(1), bit_bytes bit(9),
    day_value date, civil_value datetime(6), instant_value timestamp(6) NULL, bytes_value blob,
    enum_value enum('OPEN','PAID'), json_value json
) CHARACTER SET utf8mb4;
SET time_zone = '+05:30';
INSERT INTO `Mapping_Edge%` VALUES
    (1, 'Été, 東京', -128, 65535, 4294967295, 18446744073709551615, -9223372036854775808, 12345678901234567890123456789.123456789,
     1.25, -3.5, 2, b'1', b'101101101', '1900-01-01', '2025-02-10 12:45:00.123456', '2025-02-10 12:45:00.123456',
     x'00FF7F', 'PAID', '{"kind":"edge"}'),
    (2, '', 127, 0, 0, 0, 9223372036854775807, -0.000000001,
     -0.5, 2.0, 0, b'0', b'000000000', '2000-02-29', '2000-02-29 00:00:00', '2000-02-29 00:00:00',
     x'', 'OPEN', NULL),
    (3, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL);
