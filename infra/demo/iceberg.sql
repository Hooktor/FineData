USE FineDataIcebergDemo;
GO
CREATE OR ALTER VIEW dbo.InvoiceInitial AS SELECT invoice_id,customer_id,invoice_date,amount,status FROM dbo.Invoice WHERE invoice_id<=180;
GO
CREATE OR ALTER VIEW dbo.InvoiceAppend AS SELECT invoice_id,customer_id,invoice_date,amount,status FROM dbo.Invoice WHERE invoice_id>180;
GO
CREATE OR ALTER VIEW dbo.CustomerInitial AS SELECT customer_id,first_name,last_name,email,city,created_at FROM dbo.Customer WHERE customer_id<=60;
GO
CREATE OR ALTER VIEW dbo.CustomerAppend AS SELECT customer_id,first_name,last_name,email,city,created_at FROM dbo.Customer WHERE customer_id>60;
GO
SET NOCOUNT ON;
SELECT 'InvoiceInitial' AS fixture,COUNT_BIG(*) AS rows,SUM(amount) AS total FROM dbo.InvoiceInitial
UNION ALL SELECT 'InvoiceAppend',COUNT_BIG(*),SUM(amount) FROM dbo.InvoiceAppend
UNION ALL SELECT 'Invoice',COUNT_BIG(*),SUM(amount) FROM dbo.Invoice;
SELECT 'CustomerInitial' AS fixture,COUNT_BIG(*) AS rows FROM dbo.CustomerInitial
UNION ALL SELECT 'CustomerAppend',COUNT_BIG(*) FROM dbo.CustomerAppend;
