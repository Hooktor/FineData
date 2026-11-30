SET NOCOUNT ON;
IF DB_ID(N'$(DemoDatabase)') IS NULL CREATE DATABASE [$(DemoDatabase)];
GO
USE [$(DemoDatabase)];
SET NOCOUNT ON;
SET XACT_ABORT ON;

IF OBJECT_ID(N'dbo.Customer', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.Customer (
        customer_id bigint PRIMARY KEY, first_name nvarchar(50) NOT NULL, last_name nvarchar(50) NOT NULL,
        email nvarchar(128) NOT NULL, city nvarchar(80) NOT NULL, created_at datetime2(0) NOT NULL
    );
    CREATE TABLE dbo.Invoice (
        invoice_id bigint PRIMARY KEY, customer_id bigint NOT NULL REFERENCES dbo.Customer(customer_id),
        invoice_date date NOT NULL, amount decimal(18,2) NOT NULL, status nvarchar(24) NOT NULL
    );
    CREATE TABLE dbo.Payment (
        payment_id bigint PRIMARY KEY, invoice_id bigint NOT NULL REFERENCES dbo.Invoice(invoice_id),
        payment_date date NOT NULL, amount decimal(18,2) NOT NULL, payment_method nvarchar(24) NOT NULL
    );
    CREATE INDEX IX_Invoice_Customer ON dbo.Invoice(customer_id);
    CREATE INDEX IX_Payment_Invoice ON dbo.Payment(invoice_id);
END;

IF SUSER_ID(N'finedata_reader') IS NULL
    CREATE LOGIN finedata_reader WITH PASSWORD = '$(ReaderPassword)', CHECK_POLICY = ON;
IF USER_ID(N'finedata_reader') IS NULL CREATE USER finedata_reader FOR LOGIN finedata_reader;
GRANT SELECT ON SCHEMA::dbo TO finedata_reader;

DECLARE @count int = $(CustomerCount);
DECLARE @first bigint = COALESCE((SELECT MAX(customer_id) FROM dbo.Customer), 0);
BEGIN TRANSACTION;
WITH digit(n) AS (SELECT n FROM (VALUES(0),(1),(2),(3),(4),(5),(6),(7),(8),(9)) d(n)),
numbers(n) AS (
    SELECT 1 + a.n + 10*b.n + 100*c.n + 1000*d.n + 10000*e.n + 100000*f.n
    FROM digit a CROSS JOIN digit b CROSS JOIN digit c CROSS JOIN digit d CROSS JOIN digit e CROSS JOIN digit f
)
INSERT dbo.Customer (customer_id, first_name, last_name, email, city, created_at)
SELECT n, CHOOSE(1+n%5,N'Yasmine',N'Adam',N'Leïla',N'Omar',N'Nour'), CONCAT(N'Démo ',n),
    CONCAT('client',n,'@example.invalid'), CHOOSE(1+n%4,N'Casablanca',N'Rabat',N'Fès',N'Tanger'),
    DATEADD(day,-(n%365),CAST('2026-11-01' AS datetime2(0)))
FROM numbers WHERE n > @first AND n <= @count;

INSERT dbo.Invoice (invoice_id, customer_id, invoice_date, amount, status)
SELECT (c.customer_id-1)*3+s.n, c.customer_id, DATEADD(day,-(c.customer_id%180),CAST('2026-11-01' AS date)),
    CAST((c.customer_id%10000)*1.17 + s.n*29.95 AS decimal(18,2)), CHOOSE(s.n,N'PAID',N'PENDING',N'PAID')
FROM dbo.Customer c CROSS JOIN (VALUES(1),(2),(3)) s(n) WHERE c.customer_id > @first;

INSERT dbo.Payment (payment_id, invoice_id, payment_date, amount, payment_method)
SELECT invoice_id, invoice_id, DATEADD(day,2,invoice_date), amount, CHOOSE(1+invoice_id%3,N'CARD',N'TRANSFER',N'CASH')
FROM dbo.Invoice WHERE customer_id > @first AND status=N'PAID';
COMMIT;
SELECT 'Customers' AS metric, COUNT_BIG(*) AS value FROM dbo.Customer
UNION ALL SELECT 'Invoices', COUNT_BIG(*) FROM dbo.Invoice
UNION ALL SELECT 'Payments', COUNT_BIG(*) FROM dbo.Payment;
