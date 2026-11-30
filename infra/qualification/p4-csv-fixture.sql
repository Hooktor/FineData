USE FineDataDemo;
SET NOCOUNT ON;
IF OBJECT_ID(N'dbo.P4CsvFixture', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.P4CsvFixture (
        row_id bigint NOT NULL PRIMARY KEY,
        payload nvarchar(100) NULL,
        amount decimal(18,2) NOT NULL
    );
    INSERT dbo.P4CsvFixture(row_id,payload,amount) VALUES
        (1,NULL,0.01),(2,N'',-12.34),(3,NCHAR(233)+N',"quote"'+CHAR(13)+CHAR(10)+N'line',99999999999999.99),
        (4,N'\N',5.00);
END;
