/*
  DataTrust synthetic "monitored data estate" (local stand-in for the Snowflake / Azure SQL / ADLS sources).

  Run by docker-compose (db-init) as sa, after backend/db-init/init.sql:
    sqlcmd -S sqlserver -U sa -P "$MSSQL_SA_PASSWORD" -C -b -i estate/sql/01_estate.sql \
           -v DT_ESTATE_PASSWORD="..." DT_DB_PASSWORD="..." DT_LAKE_DB_PASSWORD="..."

  Idempotent: the database, login and user are created once; every table is dropped and re-created with
  deterministic data, so a re-run always gives the same estate. All data is synthetic.

  Seeded so the quality engine reproduces the design's Finance scorecard (Screen 2):
    gold.fact_vendor_spend   Total matches SAP ledger   0.34% difference   (fin.fact_vendor_spend vs fin.sap_ledger_totals)
    silver.sap_invoice_line  Late data under 2 hours    3 h 12 min         (fin.sap_invoice_line.loaded_at)
    gold.dim_vendor          Tax ID is unique           14 duplicates      (proc.dim_vendor.tax_id)
    silver.oracle_po_line    Valid currency code        22 rows            (proc.oracle_po_line.currency_code)
  plus a few low-severity failures (cost centre names, contract SLA range, customer emails, vendor file ids).

  Freshness: each table stores load_age_min and exposes loaded_at as a NON-persisted computed column
  (SYSUTCDATETIME() - load_age_min), so lateness stays stable however long the local stack runs.
*/
SET NOCOUNT ON;
SET XACT_ABORT ON;
GO

IF DB_ID(N'DataTrustEstate') IS NULL
    CREATE DATABASE DataTrustEstate;
GO

-- Read-only scanner login (least privilege, design section 10). Password comes from sqlcmd -v, never hard-coded.
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = N'dt_scanner')
    CREATE LOGIN dt_scanner WITH PASSWORD = N'$(DT_ESTATE_PASSWORD)', CHECK_POLICY = OFF, DEFAULT_DATABASE = DataTrustEstate;
ELSE
    ALTER LOGIN dt_scanner WITH PASSWORD = N'$(DT_ESTATE_PASSWORD)';
GO

USE DataTrustEstate;
GO

IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = N'dt_scanner')
    CREATE USER dt_scanner FOR LOGIN dt_scanner;
GO
IF IS_ROLEMEMBER(N'db_datareader', N'dt_scanner') = 0
    ALTER ROLE db_datareader ADD MEMBER dt_scanner;
GO
-- Explicitly no write rights, even if someone grants them later by role.
DENY INSERT, UPDATE, DELETE, ALTER ON DATABASE::DataTrustEstate TO dt_scanner;
GO

IF SCHEMA_ID(N'fin')  IS NULL EXEC (N'CREATE SCHEMA fin');
GO
IF SCHEMA_ID(N'proc') IS NULL EXEC (N'CREATE SCHEMA proc');
GO
IF SCHEMA_ID(N'cust') IS NULL EXEC (N'CREATE SCHEMA cust');
GO

-- Drop in dependency order (views first).
DROP VIEW  IF EXISTS fin.spend_monthly;
DROP TABLE IF EXISTS fin.sap_ledger_totals;
DROP TABLE IF EXISTS fin.fact_vendor_spend;
DROP TABLE IF EXISTS fin.sap_invoice_line;
DROP TABLE IF EXISTS fin.dim_cost_centre;
DROP TABLE IF EXISTS proc.fact_contract_sla;
DROP TABLE IF EXISTS proc.contract_register;
DROP TABLE IF EXISTS proc.oracle_po_line;
DROP TABLE IF EXISTS proc.dim_vendor;
DROP TABLE IF EXISTS cust.dim_customer;
DROP TABLE IF EXISTS dbo.estate_numbers;
GO

-- Numbers 1..10000 used by the generators below.
CREATE TABLE dbo.estate_numbers (n int NOT NULL PRIMARY KEY);
INSERT INTO dbo.estate_numbers (n)
SELECT TOP (10000) ROW_NUMBER() OVER (ORDER BY (SELECT NULL))
FROM sys.all_objects a CROSS JOIN sys.all_objects b;
GO

/* ---------------------------------------------------------------- fin.dim_cost_centre (gold.dim_cost_centre)
   180 cost centres; 6 have no name (LOW completeness failure). */
CREATE TABLE fin.dim_cost_centre (
    cost_centre_code  varchar(10)   NOT NULL PRIMARY KEY,
    cost_centre_name  nvarchar(100) NULL,
    company_code      varchar(4)    NOT NULL,
    business_unit     nvarchar(50)  NOT NULL,
    valid_from        date          NOT NULL,
    load_age_min      int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO fin.dim_cost_centre (cost_centre_code, cost_centre_name, company_code, business_unit, valid_from, load_age_min)
SELECT CONCAT('CC', 1000 + n),
       CASE WHEN n % 30 = 0 THEN NULL
            ELSE CONCAT(CHOOSE(n % 6 + 1, N'Finance ', N'Procurement ', N'Operations ', N'Sales ', N'People ', N'Technology '), N'unit ', n) END,
       CHOOSE(n % 3 + 1, '1000', '2000', '3000'),
       CHOOSE(n % 4 + 1, N'Corporate', N'Retail', N'Wholesale', N'Shared Services'),
       DATEADD(day, n, '2024-01-01'),
       720
FROM dbo.estate_numbers WHERE n <= 180;
GO

/* ---------------------------------------------------------------- proc.dim_vendor (gold.dim_vendor)
   1,200 vendors; vendors 1187..1200 reuse the tax ID of vendors 187..200 -> 14 duplicate tax IDs. */
CREATE TABLE proc.dim_vendor (
    vendor_id          varchar(10)   NOT NULL PRIMARY KEY,
    vendor_name        nvarchar(100) NOT NULL,
    tax_id             char(11)      NOT NULL,
    country_code       char(2)       NOT NULL,
    contact_email      nvarchar(120) NULL,      -- personal data: masked in failure samples
    payment_terms_days int           NOT NULL,
    is_active          bit           NOT NULL,
    load_age_min       int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO proc.dim_vendor (vendor_id, vendor_name, tax_id, country_code, contact_email, payment_terms_days, is_active, load_age_min)
SELECT CONCAT('V', 10000 + n),
       CONCAT(CHOOSE(n % 8 + 1, N'Acme', N'Globex', N'Initech', N'Umbrella', N'Stark', N'Wayne', N'Tyrell', N'Cyberdyne'),
              N' ', CHOOSE(n % 5 + 1, N'Supplies', N'Logistics', N'Services', N'Industries', N'Trading'), N' ', n),
       CAST(51000000000 + (CASE WHEN n > 1186 THEN n - 1000 ELSE n END) * 7919 AS char(11)),
       CHOOSE(n % 10 + 1, 'AU', 'AU', 'AU', 'AU', 'AU', 'AU', 'NZ', 'NZ', 'SG', 'GB'),
       CONCAT('accounts', n, '@vendor', n % 97, '.example.com'),
       CHOOSE(n % 5 + 1, 7, 14, 30, 45, 60),
       CASE WHEN n % 25 = 0 THEN 0 ELSE 1 END,
       300
FROM dbo.estate_numbers WHERE n <= 1200;
GO

/* ---------------------------------------------------------------- fin.sap_invoice_line (silver.sap_invoice_line)
   5,000 SAP invoice lines (BKPF/BSEG); the latest batch landed 3 h 12 min ago (SLA 2 h -> CRITICAL timeliness). */
CREATE TABLE fin.sap_invoice_line (
    invoice_line_id   bigint        NOT NULL PRIMARY KEY,
    invoice_id        varchar(20)   NOT NULL,
    line_no           int           NOT NULL,
    sap_doc_no        varchar(12)   NOT NULL,
    company_code      varchar(4)    NOT NULL,
    vendor_id         varchar(10)   NOT NULL,
    cost_centre_code  varchar(10)   NOT NULL,
    posting_date      date          NOT NULL,
    currency_code     char(3)       NOT NULL,
    amount            decimal(18,2) NOT NULL,
    tax_amount        decimal(18,2) NOT NULL,
    load_age_min      int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO fin.sap_invoice_line (invoice_line_id, invoice_id, line_no, sap_doc_no, company_code, vendor_id, cost_centre_code,
                                  posting_date, currency_code, amount, tax_amount, load_age_min)
SELECT n,
       CONCAT('INV-', 400000 + (n - 1) / 3),
       (n - 1) % 3 + 1,
       CONCAT('51', RIGHT(CONCAT('00000000', 1000000 + (n - 1) / 3), 8)),
       CHOOSE(n % 3 + 1, '1000', '2000', '3000'),
       CONCAT('V', 10000 + (n * 37) % 1186 + 1),
       CONCAT('CC', 1000 + (n * 13) % 180 + 1),
       DATEADD(day, (n * 7) % 150, '2026-07-01'),
       'AUD',
       CAST(100 + (n * 37) % 9000 + (n % 100) / 100.0 AS decimal(18,2)),
       CAST((100 + (n * 37) % 9000 + (n % 100) / 100.0) * 0.1 AS decimal(18,2)),
       CASE WHEN n > 4800 THEN 192 ELSE 192 + 60 * ((5000 - n) / 400) END   -- newest batch: 192 min = 3 h 12 min
FROM dbo.estate_numbers WHERE n <= 5000;
GO

/* ---------------------------------------------------------------- fin.fact_vendor_spend (gold.fact_vendor_spend)
   One row per invoice line, loaded 45 min ago. Its total is 0.34% below the SAP ledger (CRITICAL accuracy failure). */
CREATE TABLE fin.fact_vendor_spend (
    invoice_line_id   bigint        NOT NULL PRIMARY KEY,
    invoice_id        varchar(20)   NULL,
    vendor_id         varchar(10)   NOT NULL,
    cost_centre_code  varchar(10)   NOT NULL,
    company_code      varchar(4)    NOT NULL,
    fiscal_period     char(6)       NOT NULL,
    posting_date      date          NOT NULL,
    currency_code     char(3)       NOT NULL,
    amount            decimal(18,2) NOT NULL,
    tax_amount        decimal(18,2) NOT NULL,
    load_age_min      int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO fin.fact_vendor_spend (invoice_line_id, invoice_id, vendor_id, cost_centre_code, company_code, fiscal_period,
                                   posting_date, currency_code, amount, tax_amount, load_age_min)
SELECT invoice_line_id, invoice_id, vendor_id, cost_centre_code, company_code, FORMAT(posting_date, 'yyyyMM'),
       posting_date, currency_code, amount, tax_amount, 45
FROM fin.sap_invoice_line;
GO

/* ---------------------------------------------------------------- fin.sap_ledger_totals (SAP system of record)
   Ledger per company/period = spend / 0.9966, so |spend - ledger| / ledger = 0.34%. */
CREATE TABLE fin.sap_ledger_totals (
    company_code   varchar(4)    NOT NULL,
    fiscal_period  char(6)       NOT NULL,
    gl_account     varchar(10)   NOT NULL,
    amount         decimal(18,2) NOT NULL,
    extracted_at   datetime2(0)  NOT NULL,
    CONSTRAINT pk_sap_ledger_totals PRIMARY KEY (company_code, fiscal_period, gl_account)
);
INSERT INTO fin.sap_ledger_totals (company_code, fiscal_period, gl_account, amount, extracted_at)
SELECT company_code, fiscal_period, '21000000', CAST(ROUND(SUM(amount) / 0.9966, 2) AS decimal(18,2)),
       CAST(SYSUTCDATETIME() AS datetime2(0))
FROM fin.fact_vendor_spend
GROUP BY company_code, fiscal_period;
GO

/* ---------------------------------------------------------------- fin.spend_monthly (report.spend_monthly)
   The Power BI "Spend report" dataset: a view over the fact, so it always reconciles with it. */
CREATE VIEW fin.spend_monthly AS
SELECT fiscal_period, company_code, cost_centre_code,
       CAST(SUM(amount) AS decimal(18,2)) AS amount,
       COUNT_BIG(*) AS invoice_lines,
       DATEADD(minute, -540, CAST(SYSUTCDATETIME() AS datetime2(0))) AS loaded_at
FROM fin.fact_vendor_spend
GROUP BY fiscal_period, company_code, cost_centre_code;
GO

/* ---------------------------------------------------------------- proc.oracle_po_line (silver.oracle_po_line)
   3,000 Oracle purchase-order lines; every 136th line has an invalid currency code -> 22 rows (MEDIUM validity). */
CREATE TABLE proc.oracle_po_line (
    po_line_id     bigint        NOT NULL PRIMARY KEY,
    po_number      varchar(20)   NOT NULL,
    line_no        int           NOT NULL,
    vendor_id      varchar(10)   NOT NULL,
    item_desc      nvarchar(100) NOT NULL,
    quantity       decimal(12,2) NOT NULL,
    unit_price     decimal(18,2) NOT NULL,
    currency_code  varchar(5)    NOT NULL,
    need_by_date   date          NOT NULL,
    load_age_min   int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO proc.oracle_po_line (po_line_id, po_number, line_no, vendor_id, item_desc, quantity, unit_price, currency_code,
                                 need_by_date, load_age_min)
SELECT n,
       CONCAT('PO-', 700000 + (n - 1) / 4),
       (n - 1) % 4 + 1,
       CONCAT('V', 10000 + (n * 53) % 1186 + 1),
       CONCAT(CHOOSE(n % 5 + 1, N'Office supplies', N'Freight', N'IT hardware', N'Consulting', N'Maintenance'), N' item ', n % 200),
       CAST(1 + n % 50 AS decimal(12,2)),
       CAST(5 + (n * 17) % 2000 + (n % 100) / 100.0 AS decimal(18,2)),
       CASE WHEN n % 136 = 0 THEN CHOOSE((n / 136) % 4 + 1, 'XXX', 'AU$', 'usd', 'A')
            ELSE CHOOSE(n % 10 + 1, 'AUD', 'AUD', 'AUD', 'AUD', 'AUD', 'USD', 'USD', 'NZD', 'EUR', 'GBP') END,
       DATEADD(day, n % 120, '2026-09-01'),
       600
FROM dbo.estate_numbers WHERE n <= 3000;
GO

/* ---------------------------------------------------------------- proc.contract_register + proc.fact_contract_sla
   640 contract-months in both; 5 SLA percentages above 100 (LOW validity failure). */
CREATE TABLE proc.contract_register (
    contract_id    varchar(12) NOT NULL,
    period_month   char(6)     NOT NULL,
    vendor_id      varchar(10) NOT NULL,
    start_date     date        NOT NULL,
    end_date       date        NOT NULL,
    CONSTRAINT pk_contract_register PRIMARY KEY (contract_id, period_month)
);
INSERT INTO proc.contract_register (contract_id, period_month, vendor_id, start_date, end_date)
SELECT CONCAT('CT-', 5000 + (n - 1) / 8),
       FORMAT(DATEADD(month, (n - 1) % 8, '2026-03-01'), 'yyyyMM'),
       CONCAT('V', 10000 + ((n - 1) / 8 * 11) % 1186 + 1),
       DATEADD(day, -((n - 1) / 8 % 300), '2026-01-01'),
       DATEADD(day, 365 + (n - 1) / 8 % 400, '2026-01-01')
FROM dbo.estate_numbers WHERE n <= 640;
GO
CREATE TABLE proc.fact_contract_sla (
    contract_id     varchar(12)  NOT NULL,
    period_month    char(6)      NOT NULL,
    vendor_id       varchar(10)  NOT NULL,
    start_date      date         NOT NULL,
    end_date        date         NOT NULL,
    sla_target_pct  decimal(5,2) NOT NULL,
    sla_met_pct     decimal(6,2) NOT NULL,
    penalty_amount  decimal(18,2) NOT NULL,
    load_age_min    int          NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0))),
    CONSTRAINT pk_fact_contract_sla PRIMARY KEY (contract_id, period_month)
);
INSERT INTO proc.fact_contract_sla (contract_id, period_month, vendor_id, start_date, end_date, sla_target_pct, sla_met_pct,
                                    penalty_amount, load_age_min)
SELECT r.contract_id, r.period_month, r.vendor_id, r.start_date, r.end_date,
       CHOOSE(x.n % 3 + 1, 95.00, 98.00, 99.50),
       CASE WHEN x.n % 128 = 0 THEN 104.50 ELSE CAST(85 + (x.n * 7) % 15 + (x.n % 10) / 10.0 AS decimal(6,2)) END,
       CAST(CASE WHEN x.n % 9 = 0 THEN 250 * (x.n % 4) ELSE 0 END AS decimal(18,2)),
       1080
FROM (SELECT contract_id, period_month, vendor_id, start_date, end_date,
             ROW_NUMBER() OVER (ORDER BY contract_id, period_month) AS n
      FROM proc.contract_register) r
JOIN (SELECT n FROM dbo.estate_numbers WHERE n <= 640) x ON x.n = r.n;
GO

/* ---------------------------------------------------------------- cust.dim_customer (gold.dim_customer)
   2,000 customers with personal data (name, email, phone); 9 malformed emails (MEDIUM validity, samples masked). */
CREATE TABLE cust.dim_customer (
    customer_id    varchar(10)   NOT NULL PRIMARY KEY,
    customer_name  nvarchar(100) NOT NULL,    -- personal
    email          nvarchar(120) NOT NULL,    -- personal
    phone          varchar(20)   NULL,        -- personal
    state_code     varchar(3)    NOT NULL,
    segment        varchar(20)   NOT NULL,
    created_at     datetime2(0)  NOT NULL,
    load_age_min   int           NOT NULL,
    loaded_at AS DATEADD(minute, -load_age_min, CAST(SYSUTCDATETIME() AS datetime2(0)))
);
INSERT INTO cust.dim_customer (customer_id, customer_name, email, phone, state_code, segment, created_at, load_age_min)
SELECT CONCAT('C', 200000 + n),
       CONCAT(CHOOSE(n % 8 + 1, N'Alex', N'Sam', N'Jordan', N'Taylor', N'Casey', N'Morgan', N'Riley', N'Jamie'), N' Customer', n),
       CASE WHEN n % 222 = 0 THEN CONCAT('customer', n, '.example.com')         -- missing @
            ELSE CONCAT('customer', n, '@mail', n % 13, '.example.com') END,
       CONCAT('+61 4', RIGHT(CONCAT('00000000', n * 4243 % 100000000), 8)),
       CHOOSE(n % 8 + 1, 'NSW', 'VIC', 'QLD', 'WA', 'SA', 'TAS', 'ACT', 'NT'),
       CHOOSE(n % 3 + 1, 'Retail', 'Business', 'Enterprise'),
       DATEADD(hour, -n * 5, '2026-12-01T00:00:00'),
       240
FROM dbo.estate_numbers WHERE n <= 2000;
GO

DROP TABLE dbo.estate_numbers;
GO

PRINT 'DataTrustEstate ready: fin, proc, cust synthetic tables; dt_scanner is read-only.';
GO
