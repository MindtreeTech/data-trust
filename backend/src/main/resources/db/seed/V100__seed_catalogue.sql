-- Synthetic seed (dev/local only): people, domains, ~40 datasets, columns, glossary, lineage, usage and changes.
-- All names, companies and figures are illustrative. Times are relative to the seed time; the backend's
-- DevSeedAdjuster shifts them at startup so the screens look current whenever the stack runs.

INSERT INTO dt.person (id, display_name, email, team) VALUES
 ('p-consumer', N'L. Analyst',       'l.analyst@datatrust.example',  N'Finance Analytics'),
 ('p-owner',    N'Finance Data',     'f.owner@datatrust.example',    N'Finance Data'),
 ('p-owner2',   N'Procurement',      'p.owner@datatrust.example',    N'Procurement'),
 ('p-steward',  N'S. Steward',       's.steward@datatrust.example',  N'Data Office'),
 ('p-engineer', N'Data Engineering', 'd.engineer@datatrust.example', N'Data Engineering'),
 ('p-admin',    N'Platform Admin',   'platform.admin@datatrust.example', N'Platform'),
 ('p-pipeline', N'quality-engine',   NULL,                           N'Platform'),
 ('p-manager',  N'M. Manager',       'm.manager@datatrust.example',  N'Finance'),
 ('p-cust',     N'Customer Data',    'c.owner@datatrust.example',    N'Customer Data'),
 ('p-ppl',      N'People Data',      'h.owner@datatrust.example',    N'People & Culture');

INSERT INTO dt.domain (code, name, owner_person_id, score_target) VALUES
 ('FIN',  N'Finance',     'p-owner',  95),
 ('PROC', N'Procurement', 'p-owner2', 95),
 ('CUST', N'Customer',    'p-cust',   95),
 ('PPL',  N'People',      'p-ppl',    95);

-- Dataset catalogue. n = short number used in ids; age_min = minutes since last load at seed time;
-- score = today's overall score; cert_days = days since certification (CERTIFIED only).
DECLARE @ds TABLE (
    n INT, qn VARCHAR(256), name NVARCHAR(200), descr NVARCHAR(2000), domain VARCHAR(10), owner VARCHAR(40),
    team NVARCHAR(100), src VARCHAR(40), layer VARCHAR(20), atype VARCHAR(20), class VARCHAR(20), rows_ BIGINT,
    age_min INT, sla_h INT, cert VARCHAR(20), score DECIMAL(5, 1), cert_days INT);

INSERT INTO @ds VALUES
 -- Finance (mean of today's scores = 93.0)
 (1,  'gold.fact_vendor_spend',  N'Spend by invoice line', N'Invoice-line spend by vendor, cost centre and category, reconciled daily to the SAP ledger.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'gold', 'table', 'CONFIDENTIAL', 48210334, 125, 4, 'CERTIFIED', 98, 200),
 (2,  'gold.dim_vendor',         N'Vendor master',          N'Conformed vendor dimension with tax IDs, regions and payment terms.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'gold', 'table', 'INTERNAL', 18240, 365, 24, 'CERTIFIED', 94, 260),
 (3,  'silver.sap_invoice_line', N'SAP invoice lines',      N'Standardised SAP accounts payable invoice lines (BKPF/BSEG).', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'silver', 'table', 'CONFIDENTIAL', 1204551, 130, 4, 'IN_REVIEW', 91, NULL),
 (4,  'report.spend_monthly',    N'Monthly spend report',   N'Power BI report of monthly spend by cost centre and category.', 'FIN', 'p-owner', N'Finance Data', 'Power BI', 'report', 'report', 'CONFIDENTIAL', NULL, 1450, 36, 'CERTIFIED', 96, 150),
 (5,  'gold.fact_contract_sla',  N'Contract SLA performance', N'Supplier contract SLA performance by period, with SLA bands.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'gold', 'table', 'INTERNAL', 96512, 1460, 36, 'IN_REVIEW', 89, NULL),
 (6,  'gold.dim_cost_centre',    N'Cost centres',           N'Cost centre hierarchy with business units and managers.', 'FIN', 'p-owner', N'Finance Data', 'Snowflake', 'gold', 'table', 'INTERNAL', 2140, 1200, 24, 'CERTIFIED', 95, 300),
 (7,  'silver.invoice_line',     N'Invoice lines (all sources)', N'Invoice lines from SAP and Oracle, conformed to one model.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'silver', 'table', 'CONFIDENTIAL', 3310228, 192, 2, 'NOT_CERTIFIED', 88, NULL),
 (8,  'silver.vendor',           N'Vendor (conformed)',     N'Vendors from the vendor master, de-duplicated and conformed.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'silver', 'table', 'INTERNAL', 18977, 300, 24, 'CERTIFIED', 95, 120),
 (9,  'gold.fact_gl_balance',    N'General ledger balances', N'Daily general ledger balances by account and cost centre.', 'FIN', 'p-owner', N'Finance Data', 'Snowflake', 'gold', 'table', 'CONFIDENTIAL', 5402211, 480, 24, 'CERTIFIED', 97, 330),
 (10, 'gold.fact_budget',        N'Budget by cost centre',  N'Approved budget and forecast by cost centre and month.', 'FIN', 'p-owner', N'Finance Data', 'Snowflake', 'gold', 'table', 'INTERNAL', 61440, 1800, 48, 'CERTIFIED', 92, 60),
 (11, 'silver.gl_journal',       N'GL journal lines',       N'General ledger journal lines from SAP.', 'FIN', 'p-owner', N'Finance Data', 'Databricks', 'silver', 'table', 'CONFIDENTIAL', 22104332, 180, 12, 'IN_REVIEW', 93, NULL),
 (12, 'bronze.sap_bkpf',         N'SAP BKPF/BSEG extract',  N'Raw SAP accounting document extract landed in ADLS.', 'FIN', 'p-owner', N'Finance Data', 'ADLS', 'bronze', 'file', 'CONFIDENTIAL', 1310002, 120, 6, 'NOT_CERTIFIED', 90, NULL),
 (13, 'silver.exchange_rate',    N'Daily exchange rates',   N'Daily closing exchange rates by currency pair.', 'FIN', 'p-owner', N'Finance Data', 'Azure SQL', 'silver', 'table', 'PUBLIC', 9125, 600, 26, 'CERTIFIED', 91, 40),
 -- Procurement
 (21, 'silver.oracle_po_line',   N'Oracle PO lines',        N'Purchase order lines from Oracle EBS.', 'PROC', 'p-owner2', N'Procurement', 'Databricks', 'silver', 'table', 'INTERNAL', 804112, 1500, 24, 'IN_REVIEW', 82, NULL),
 (22, 'bronze.vendor_files',     N'Vendor onboarding files', N'Supplier onboarding files uploaded by the procurement team.', 'PROC', 'p-owner2', N'Procurement', 'ADLS', 'bronze', 'file', 'CONFIDENTIAL', 4410, 245, 24, 'NOT_CERTIFIED', 67, NULL),
 (23, 'gold.fact_purchase_order', N'Purchase orders',       N'Purchase orders with approval and receipt status.', 'PROC', 'p-owner2', N'Procurement', 'Snowflake', 'gold', 'table', 'INTERNAL', 1209331, 360, 24, 'CERTIFIED', 95, 210),
 (24, 'gold.dim_supplier',       N'Supplier',               N'Supplier dimension used by procurement reporting.', 'PROC', 'p-owner2', N'Procurement', 'Snowflake', 'gold', 'table', 'INTERNAL', 12001, 720, 24, 'CERTIFIED', 93, 180),
 (25, 'silver.contract',         N'Contracts',              N'Supplier contracts with terms, start and end dates.', 'PROC', 'p-owner2', N'Procurement', 'Azure SQL', 'silver', 'table', 'CONFIDENTIAL', 3304, 540, 24, 'IN_REVIEW', 90, NULL),
 (26, 'gold.fact_supplier_performance', N'Supplier performance', N'On-time delivery and quality by supplier and month.', 'PROC', 'p-owner2', N'Procurement', 'Databricks', 'gold', 'table', 'INTERNAL', 44120, 840, 24, 'CERTIFIED', 92, 140),
 (27, 'report.supplier_scorecard', N'Supplier scorecard',   N'Power BI supplier scorecard for category managers.', 'PROC', 'p-owner2', N'Procurement', 'Power BI', 'report', 'report', 'INTERNAL', NULL, 1440, 36, 'CERTIFIED', 94, 100),
 (28, 'silver.po_receipt',       N'Goods receipts',         N'Goods receipt lines matched to purchase orders.', 'PROC', 'p-owner2', N'Procurement', 'Databricks', 'silver', 'table', 'INTERNAL', 640221, 300, 12, 'NOT_CERTIFIED', 86, NULL),
 (29, 'gold.dim_category',       N'Spend category',         N'Spend category hierarchy (UNSPSC based).', 'PROC', 'p-owner2', N'Procurement', 'Snowflake', 'gold', 'table', 'PUBLIC', 812, 2880, 72, 'CERTIFIED', 97, 40),
 (30, 'bronze.oracle_po_raw',    N'Oracle PO extract',      N'Raw Oracle purchasing extract.', 'PROC', 'p-owner2', N'Procurement', 'ADLS', 'bronze', 'file', 'INTERNAL', 822004, 180, 12, 'NOT_CERTIFIED', 78, NULL),
 (31, 'silver.invoice_match',    N'Three-way invoice match', N'Invoice, PO and receipt match results.', 'PROC', 'p-owner2', N'Procurement', 'Databricks', 'silver', 'table', 'INTERNAL', 512390, 420, 24, 'NOT_CERTIFIED', 85, NULL),
 -- Customer
 (41, 'gold.dim_customer',       N'Customer',               N'Customer master with segment and country. Contains personal data.', 'CUST', 'p-cust', N'Customer Data', 'Snowflake', 'gold', 'table', 'RESTRICTED', 402118, 600, 24, 'CERTIFIED', 96, 220),
 (42, 'silver.crm_account',      N'CRM accounts',           N'Accounts from the CRM, standardised.', 'CUST', 'p-cust', N'Customer Data', 'Azure SQL', 'silver', 'table', 'CONFIDENTIAL', 98012, 400, 24, 'IN_REVIEW', 89, NULL),
 (43, 'gold.fact_sales_order',   N'Sales orders',           N'Sales order lines with product and customer keys.', 'CUST', 'p-cust', N'Customer Data', 'Snowflake', 'gold', 'table', 'INTERNAL', 7710223, 240, 12, 'CERTIFIED', 95, 190),
 (44, 'silver.customer_contact', N'Customer contacts',      N'Customer contact points (email, phone). Contains personal data.', 'CUST', 'p-cust', N'Customer Data', 'Azure SQL', 'silver', 'table', 'RESTRICTED', 512004, 500, 24, 'NOT_CERTIFIED', 84, NULL),
 (45, 'report.customer_churn',   N'Customer churn',         N'Power BI churn analysis by segment.', 'CUST', 'p-cust', N'Customer Data', 'Power BI', 'report', 'report', 'CONFIDENTIAL', NULL, 1440, 48, 'CERTIFIED', 93, 160),
 (46, 'gold.fact_service_case',  N'Service cases',          N'Customer service cases and resolution times.', 'CUST', 'p-cust', N'Customer Data', 'Databricks', 'gold', 'table', 'INTERNAL', 310224, 360, 24, 'NOT_CERTIFIED', 88, NULL),
 (47, 'bronze.crm_events',       N'CRM event stream',       N'Raw CRM change events.', 'CUST', 'p-cust', N'Customer Data', 'ADLS', 'bronze', 'file', 'INTERNAL', 92004112, 60, 2, 'NOT_CERTIFIED', 75, NULL),
 (48, 'silver.web_session',      N'Web sessions',           N'Sessionised web analytics events.', 'CUST', 'p-cust', N'Customer Data', 'Databricks', 'silver', 'table', 'INTERNAL', 40122009, 200, 6, 'NOT_CERTIFIED', 81, NULL),
 (49, 'gold.dim_product',        N'Product',                N'Product dimension with category and brand.', 'CUST', 'p-cust', N'Customer Data', 'Snowflake', 'gold', 'table', 'PUBLIC', 22410, 900, 24, 'CERTIFIED', 98, 280),
 (50, 'report.sales_dashboard',  N'Sales dashboard',        N'Power BI daily sales dashboard.', 'CUST', 'p-cust', N'Customer Data', 'Power BI', 'report', 'report', 'INTERNAL', NULL, 1440, 36, 'CERTIFIED', 94, 130),
 -- People
 (61, 'gold.dim_employee',       N'Employee',               N'Employee dimension. Contains personal data.', 'PPL', 'p-ppl', N'People & Culture', 'Snowflake', 'gold', 'table', 'RESTRICTED', 8120, 700, 24, 'CERTIFIED', 95, 240),
 (62, 'silver.payroll_run',      N'Payroll runs',           N'Payroll run lines by employee and period. Contains personal data.', 'PPL', 'p-ppl', N'People & Culture', 'Azure SQL', 'silver', 'table', 'RESTRICTED', 410220, 1300, 48, 'IN_REVIEW', 91, NULL),
 (63, 'gold.fact_headcount',     N'Headcount',              N'Monthly headcount and FTE by department.', 'PPL', 'p-ppl', N'People & Culture', 'Databricks', 'gold', 'table', 'CONFIDENTIAL', 9120, 1000, 48, 'CERTIFIED', 96, 170),
 (64, 'report.workforce_overview', N'Workforce overview',   N'Power BI workforce overview for leaders.', 'PPL', 'p-ppl', N'People & Culture', 'Power BI', 'report', 'report', 'CONFIDENTIAL', NULL, 1440, 48, 'CERTIFIED', 94, 110),
 (65, 'silver.leave_balance',    N'Leave balances',         N'Leave balances by employee and leave type.', 'PPL', 'p-ppl', N'People & Culture', 'Azure SQL', 'silver', 'table', 'CONFIDENTIAL', 24110, 800, 24, 'NOT_CERTIFIED', 87, NULL),
 (66, 'bronze.hr_extract',       N'HR system extract',      N'Raw HR system extract. Contains personal data.', 'PPL', 'p-ppl', N'People & Culture', 'ADLS', 'bronze', 'file', 'RESTRICTED', 8402, 300, 24, 'NOT_CERTIFIED', 79, NULL);

INSERT INTO dt.dataset_profile (id, qualified_name, name, description, domain_code, owner_person_id, steward_person_id,
    owner_team, source_system, layer, asset_type, classification, row_count, last_load_at, freshness_sla_hours,
    certification_status, certified_at, certified_by, certification_expires_at, updated_at)
SELECT CONCAT('6d1f0e2a-5b7c-4c11-9a00-0000000000', RIGHT(CONCAT('0', n), 2)), qn, name, descr, domain, owner,
       'p-steward', team, src, layer, atype, class, rows_, DATEADD(minute, -age_min, SYSUTCDATETIME()), sla_h, cert,
       CASE WHEN cert_days IS NULL THEN NULL ELSE DATEADD(day, -cert_days, SYSUTCDATETIME()) END,
       CASE WHEN cert_days IS NULL THEN NULL ELSE owner END,
       CASE WHEN cert_days IS NULL THEN NULL ELSE DATEADD(day, 365 - cert_days, SYSUTCDATETIME()) END,
       SYSUTCDATETIME()
FROM @ds;

-- Seed-only lookup of the intended scores, used by the quality seed.
CREATE TABLE dt.dev_seed_dataset (qualified_name VARCHAR(256) NOT NULL PRIMARY KEY, n INT NOT NULL, score DECIMAL(5, 1) NOT NULL);
INSERT INTO dt.dev_seed_dataset (qualified_name, n, score) SELECT qn, n, score FROM @ds;

-- Columns: detailed for the mock-up datasets, generic for the rest.
DECLARE @col TABLE (qn VARCHAR(256), ord INT, name VARCHAR(128), dtype VARCHAR(64), descr NVARCHAR(1000), class VARCHAR(20), personal BIT);
INSERT INTO @col VALUES
 ('gold.fact_vendor_spend', 1, 'invoice_id', 'varchar(20)', N'Invoice document number', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 2, 'invoice_line_no', 'int', N'Line number within the invoice', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 3, 'vendor_id', 'varchar(12)', N'Vendor key (gold.dim_vendor)', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 4, 'cost_centre_code', 'varchar(10)', N'Cost centre key (gold.dim_cost_centre)', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 5, 'category_code', 'varchar(10)', N'Spend category', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 6, 'amount', 'decimal(18,2)', N'Line amount excluding tax, in document currency', 'CONFIDENTIAL', 0),
 ('gold.fact_vendor_spend', 7, 'tax_amount', 'decimal(18,2)', N'Tax amount (added 21 Oct)', 'CONFIDENTIAL', 0),
 ('gold.fact_vendor_spend', 8, 'currency_code', 'char(3)', N'ISO 4217 currency code', 'PUBLIC', 0),
 ('gold.fact_vendor_spend', 9, 'posting_date', 'date', N'Posting date in the ledger', 'INTERNAL', 0),
 ('gold.fact_vendor_spend', 10, 'approver_email', 'varchar(200)', N'Email of the invoice approver', 'CONFIDENTIAL', 1),
 ('gold.dim_vendor', 1, 'vendor_id', 'varchar(12)', N'Vendor key', 'INTERNAL', 0),
 ('gold.dim_vendor', 2, 'vendor_name', 'nvarchar(200)', N'Registered vendor name', 'INTERNAL', 0),
 ('gold.dim_vendor', 3, 'tax_id', 'varchar(20)', N'Vendor tax ID (ABN)', 'CONFIDENTIAL', 0),
 ('gold.dim_vendor', 4, 'supplier_region', 'varchar(20)', N'Supplier region', 'INTERNAL', 0),
 ('gold.dim_vendor', 5, 'payment_terms', 'varchar(10)', N'Payment terms code', 'INTERNAL', 0),
 ('gold.dim_vendor', 6, 'contact_email', 'varchar(200)', N'Vendor contact email', 'CONFIDENTIAL', 1),
 ('silver.sap_invoice_line', 1, 'belnr', 'varchar(10)', N'SAP document number', 'INTERNAL', 0),
 ('silver.sap_invoice_line', 2, 'buzei', 'int', N'Line item', 'INTERNAL', 0),
 ('silver.sap_invoice_line', 3, 'bukrs', 'varchar(4)', N'Company code', 'INTERNAL', 0),
 ('silver.sap_invoice_line', 4, 'lifnr', 'varchar(10)', N'Vendor number', 'INTERNAL', 0),
 ('silver.sap_invoice_line', 5, 'wrbtr', 'decimal(18,2)', N'Amount in document currency', 'CONFIDENTIAL', 0),
 ('silver.sap_invoice_line', 6, 'waers', 'char(3)', N'Currency code', 'PUBLIC', 0),
 ('silver.sap_invoice_line', 7, 'budat', 'date', N'Posting date', 'INTERNAL', 0),
 ('report.spend_monthly', 1, 'month', 'date', N'Reporting month', 'INTERNAL', 0),
 ('report.spend_monthly', 2, 'cost_centre', 'varchar(10)', NULL, 'INTERNAL', 0),
 ('report.spend_monthly', 3, 'category', 'varchar(50)', NULL, 'INTERNAL', 0),
 ('report.spend_monthly', 4, 'spend_amount', 'decimal(18,2)', N'Spend in AUD', 'CONFIDENTIAL', 0),
 ('gold.fact_contract_sla', 1, 'contract_id', 'varchar(20)', N'Contract key', 'INTERNAL', 0),
 ('gold.fact_contract_sla', 2, 'supplier_id', 'varchar(12)', N'Supplier key', 'INTERNAL', 0),
 ('gold.fact_contract_sla', 3, 'period', 'date', N'Reporting period', 'INTERNAL', 0),
 ('gold.fact_contract_sla', 4, 'on_time_pct', 'decimal(5,2)', N'On-time delivery percentage', 'INTERNAL', 0),
 ('gold.fact_contract_sla', 5, 'sla_band', 'varchar(10)', N'Legacy SLA band (proposed for removal)', 'INTERNAL', 0),
 ('gold.dim_cost_centre', 1, 'cost_centre_code', 'varchar(10)', N'Cost centre key', 'INTERNAL', 0),
 ('gold.dim_cost_centre', 2, 'cost_centre_name', 'nvarchar(100)', N'Cost centre name', 'INTERNAL', 0),
 ('gold.dim_cost_centre', 3, 'business_unit', 'nvarchar(100)', N'Business unit', 'INTERNAL', 0),
 ('gold.dim_cost_centre', 4, 'manager_name', 'nvarchar(100)', N'Cost centre manager', 'CONFIDENTIAL', 1),
 ('silver.invoice_line', 1, 'invoice_id', 'varchar(20)', N'Invoice number', 'INTERNAL', 0),
 ('silver.invoice_line', 2, 'line_no', 'int', NULL, 'INTERNAL', 0),
 ('silver.invoice_line', 3, 'source', 'varchar(10)', N'SAP or ORACLE', 'INTERNAL', 0),
 ('silver.invoice_line', 4, 'amount', 'decimal(18,2)', NULL, 'CONFIDENTIAL', 0),
 ('silver.invoice_line', 5, 'currency_code', 'char(3)', NULL, 'PUBLIC', 0),
 ('silver.invoice_line', 6, 'loaded_at', 'datetime2', N'Load timestamp', 'INTERNAL', 0),
 ('silver.vendor', 1, 'vendor_id', 'varchar(12)', NULL, 'INTERNAL', 0),
 ('silver.vendor', 2, 'vendor_name', 'nvarchar(200)', NULL, 'INTERNAL', 0),
 ('silver.vendor', 3, 'tax_id', 'varchar(20)', NULL, 'CONFIDENTIAL', 0),
 ('silver.vendor', 4, 'region', 'varchar(20)', NULL, 'INTERNAL', 0),
 ('gold.dim_customer', 1, 'customer_id', 'varchar(12)', N'Customer key', 'INTERNAL', 0),
 ('gold.dim_customer', 2, 'full_name', 'nvarchar(200)', N'Customer full name', 'RESTRICTED', 1),
 ('gold.dim_customer', 3, 'email', 'varchar(200)', N'Primary email', 'RESTRICTED', 1),
 ('gold.dim_customer', 4, 'phone', 'varchar(30)', N'Primary phone', 'RESTRICTED', 1),
 ('gold.dim_customer', 5, 'segment', 'varchar(20)', N'Customer segment', 'INTERNAL', 0),
 ('gold.dim_customer', 6, 'country', 'char(2)', N'Country code', 'PUBLIC', 0),
 ('silver.customer_contact', 1, 'contact_id', 'varchar(12)', NULL, 'INTERNAL', 0),
 ('silver.customer_contact', 2, 'customer_id', 'varchar(12)', NULL, 'INTERNAL', 0),
 ('silver.customer_contact', 3, 'email', 'varchar(200)', NULL, 'RESTRICTED', 1),
 ('silver.customer_contact', 4, 'phone', 'varchar(30)', NULL, 'RESTRICTED', 1),
 ('silver.customer_contact', 5, 'preferred_channel', 'varchar(10)', NULL, 'INTERNAL', 0),
 ('gold.dim_employee', 1, 'employee_id', 'varchar(10)', NULL, 'INTERNAL', 0),
 ('gold.dim_employee', 2, 'full_name', 'nvarchar(200)', NULL, 'RESTRICTED', 1),
 ('gold.dim_employee', 3, 'date_of_birth', 'date', NULL, 'RESTRICTED', 1),
 ('gold.dim_employee', 4, 'department', 'nvarchar(100)', NULL, 'INTERNAL', 0),
 ('gold.dim_employee', 5, 'grade', 'varchar(5)', NULL, 'CONFIDENTIAL', 0),
 ('silver.payroll_run', 1, 'employee_id', 'varchar(10)', NULL, 'INTERNAL', 0),
 ('silver.payroll_run', 2, 'pay_period', 'date', NULL, 'INTERNAL', 0),
 ('silver.payroll_run', 3, 'gross_pay', 'decimal(18,2)', NULL, 'RESTRICTED', 0),
 ('silver.payroll_run', 4, 'bank_account', 'varchar(30)', NULL, 'RESTRICTED', 1),
 ('bronze.hr_extract', 1, 'employee_id', 'varchar(10)', NULL, 'INTERNAL', 0),
 ('bronze.hr_extract', 2, 'tax_file_number', 'varchar(11)', NULL, 'RESTRICTED', 1),
 ('bronze.hr_extract', 3, 'home_address', 'nvarchar(400)', NULL, 'RESTRICTED', 1);

INSERT INTO dt.dataset_column (dataset_id, name, ordinal, data_type, description, classification, is_personal)
SELECT d.id, c.name, c.ord, c.dtype, c.descr, c.class, c.personal
FROM @col c JOIN dt.dataset_profile d ON d.qualified_name = c.qn;

-- Generic columns for datasets without detailed columns.
INSERT INTO dt.dataset_column (dataset_id, name, ordinal, data_type, description, classification, is_personal)
SELECT d.id, v.name, v.ord, v.dtype, v.descr, 'INTERNAL', 0
FROM dt.dataset_profile d
CROSS APPLY (VALUES
    (1, CONCAT(REPLACE(REPLACE(SUBSTRING(d.qualified_name, CHARINDEX('.', d.qualified_name) + 1, 200), 'fact_', ''), 'dim_', ''), '_id'), 'varchar(20)', N'Business key'),
    (2, 'description', 'nvarchar(400)', N'Descriptive attribute'),
    (3, 'amount', 'decimal(18,2)', N'Measure'),
    (4, 'updated_at', 'datetime2', N'Last update time')
) v(ord, name, dtype, descr)
WHERE NOT EXISTS (SELECT 1 FROM dt.dataset_column x WHERE x.dataset_id = d.id);

-- Glossary
INSERT INTO dt.glossary_term (id, term, definition, domain_code, steward_person_id) VALUES
 ('g-spend',        N'Spend',           N'Money paid or committed to external vendors, excluding tax, recognised at invoice posting.', 'FIN', 'p-steward'),
 ('g-vendor',       N'Vendor',          N'An external party that supplies goods or services and is set up in the vendor master.', 'FIN', 'p-steward'),
 ('g-invoice-line', N'Invoice line',    N'One line of a vendor invoice: amount, tax, cost centre and category.', 'FIN', 'p-steward'),
 ('g-cost-centre',  N'Cost centre',     N'An organisational unit that budgets and is charged for spend.', 'FIN', 'p-steward'),
 ('g-tax-id',       N'Tax ID',          N'The vendor''s registered tax identifier (ABN in Australia). Must be unique per vendor.', 'FIN', 'p-steward'),
 ('g-ledger',       N'General ledger',  N'The system of record for financial postings (SAP).', 'FIN', 'p-steward'),
 ('g-po',           N'Purchase order',  N'An approved commitment to buy goods or services from a supplier.', 'PROC', 'p-steward'),
 ('g-supplier',     N'Supplier',        N'A vendor managed by procurement under a contract.', 'PROC', 'p-steward'),
 ('g-customer',     N'Customer',        N'A person or organisation that buys from us. Customer details are personal data.', 'CUST', 'p-steward'),
 ('g-churn',        N'Churn',           N'A customer who has not purchased for 12 months.', 'CUST', 'p-steward'),
 ('g-headcount',    N'Headcount',       N'Number of employees at month end, excluding contractors.', 'PPL', 'p-steward'),
 ('g-fte',          N'FTE',             N'Full-time equivalent: contracted hours divided by standard full-time hours.', 'PPL', 'p-steward');

INSERT INTO dt.glossary_term_dataset (term_id, dataset_id)
SELECT t.term_id, d.id FROM (VALUES
 ('g-spend', 'gold.fact_vendor_spend'), ('g-spend', 'report.spend_monthly'), ('g-invoice-line', 'gold.fact_vendor_spend'),
 ('g-invoice-line', 'silver.invoice_line'), ('g-invoice-line', 'silver.sap_invoice_line'), ('g-vendor', 'gold.dim_vendor'),
 ('g-vendor', 'silver.vendor'), ('g-tax-id', 'gold.dim_vendor'), ('g-cost-centre', 'gold.dim_cost_centre'),
 ('g-cost-centre', 'gold.fact_budget'), ('g-ledger', 'gold.fact_gl_balance'), ('g-ledger', 'silver.gl_journal'),
 ('g-po', 'gold.fact_purchase_order'), ('g-po', 'silver.oracle_po_line'), ('g-supplier', 'gold.dim_supplier'),
 ('g-supplier', 'report.supplier_scorecard'), ('g-customer', 'gold.dim_customer'), ('g-churn', 'report.customer_churn'),
 ('g-headcount', 'gold.fact_headcount'), ('g-fte', 'gold.fact_headcount')
) t(term_id, qn) JOIN dt.dataset_profile d ON d.qualified_name = t.qn;

-- Lineage for gold.fact_vendor_spend (screen 3)
INSERT INTO dt.lineage_node (id, name, node_type, subtitle, dataset_id) VALUES
 ('src-sap-bkpf',      N'SAP BKPF, BSEG',  'source', N'SAP S/4HANA', NULL),
 ('src-oracle-inv',    N'Oracle invoices', 'source', N'Oracle EBS', NULL),
 ('src-vendor-master', N'Vendor master',   'source', N'MDM hub', NULL);

INSERT INTO dt.lineage_node (id, name, node_type, subtitle, dataset_id)
SELECT 'rep-spend', N'Spend report', 'report', N'Power BI', id FROM dt.dataset_profile WHERE qualified_name = 'report.spend_monthly';
INSERT INTO dt.lineage_node (id, name, node_type, subtitle, dataset_id)
SELECT 'rep-supplier', N'Supplier scorecard', 'report', N'Power BI', id FROM dt.dataset_profile WHERE qualified_name = 'report.supplier_scorecard';

-- One dataset node per dataset (except two without lineage), named by qualified name.
INSERT INTO dt.lineage_node (id, name, node_type, subtitle, dataset_id)
SELECT CONCAT('ds-', d.qualified_name), d.qualified_name, 'dataset',
       CASE d.source_system WHEN 'Databricks' THEN N'Databricks job' WHEN 'Snowflake' THEN N'Snowflake table'
            WHEN 'Azure SQL' THEN N'Azure SQL table' WHEN 'ADLS' THEN N'ADLS landing' ELSE d.source_system END,
       d.id
FROM dt.dataset_profile d
WHERE d.layer <> 'report' AND d.qualified_name NOT IN ('bronze.vendor_files', 'silver.web_session');

INSERT INTO dt.lineage_node (id, name, node_type, subtitle, dataset_id)
SELECT CONCAT('rep-', d.qualified_name), d.name, 'report', N'Power BI', d.id
FROM dt.dataset_profile d
WHERE d.layer = 'report' AND d.qualified_name NOT IN ('report.spend_monthly', 'report.supplier_scorecard');

INSERT INTO dt.lineage_edge (from_node_id, to_node_id) VALUES
 ('src-sap-bkpf', 'ds-silver.invoice_line'),
 ('src-oracle-inv', 'ds-silver.invoice_line'),
 ('src-vendor-master', 'ds-silver.vendor'),
 ('ds-silver.invoice_line', 'ds-gold.fact_vendor_spend'),
 ('ds-silver.vendor', 'ds-gold.fact_vendor_spend'),
 ('ds-gold.fact_vendor_spend', 'rep-spend'),
 ('ds-gold.fact_vendor_spend', 'rep-supplier'),
 -- elsewhere in the estate
 ('ds-bronze.sap_bkpf', 'ds-silver.sap_invoice_line'),
 ('ds-bronze.sap_bkpf', 'ds-silver.gl_journal'),
 ('ds-silver.gl_journal', 'ds-gold.fact_gl_balance'),
 ('ds-silver.vendor', 'ds-gold.dim_vendor'),
 ('ds-gold.dim_cost_centre', 'ds-gold.fact_budget'),
 ('ds-silver.exchange_rate', 'ds-gold.fact_gl_balance'),
 ('ds-silver.oracle_po_line', 'ds-gold.fact_contract_sla'),
 ('ds-silver.contract', 'ds-gold.fact_contract_sla'),
 ('ds-bronze.oracle_po_raw', 'ds-silver.oracle_po_line'),
 ('ds-silver.oracle_po_line', 'ds-gold.fact_purchase_order'),
 ('ds-silver.po_receipt', 'ds-silver.invoice_match'),
 ('ds-gold.fact_purchase_order', 'ds-silver.invoice_match'),
 ('ds-gold.dim_supplier', 'ds-gold.fact_supplier_performance'),
 ('ds-gold.fact_supplier_performance', 'rep-supplier'),
 ('ds-gold.dim_category', 'ds-gold.fact_purchase_order'),
 ('ds-bronze.crm_events', 'ds-silver.crm_account'),
 ('ds-silver.crm_account', 'ds-gold.dim_customer'),
 ('ds-silver.customer_contact', 'ds-gold.dim_customer'),
 ('ds-gold.dim_customer', 'ds-gold.fact_sales_order'),
 ('ds-gold.dim_product', 'ds-gold.fact_sales_order'),
 ('ds-gold.fact_sales_order', 'rep-report.sales_dashboard'),
 ('ds-gold.dim_customer', 'rep-report.customer_churn'),
 ('ds-gold.fact_service_case', 'rep-report.customer_churn'),
 ('ds-bronze.hr_extract', 'ds-gold.dim_employee'),
 ('ds-bronze.hr_extract', 'ds-silver.payroll_run'),
 ('ds-bronze.hr_extract', 'ds-silver.leave_balance'),
 ('ds-gold.dim_employee', 'ds-gold.fact_headcount'),
 ('ds-gold.fact_headcount', 'rep-report.workforce_overview');

-- Change impact (screen 3) and the schema change in screen 5 (6 downstream assets).
INSERT INTO dt.downstream_usage (dataset_id, asset_name, asset_type, owner_team, users_30d)
SELECT d.id, u.asset, u.atype, u.owner, u.users FROM (VALUES
 ('gold.fact_vendor_spend', N'Spend report', N'Power BI', N'Finance Analytics', 184),
 ('gold.fact_vendor_spend', N'Supplier scorecard', N'Power BI', N'Procurement', 63),
 ('gold.fact_vendor_spend', N'Budget forecast', N'Snowflake view', N'FP&A', 21),
 ('gold.fact_contract_sla', N'Contract SLA dashboard', N'Power BI', N'Procurement', 92),
 ('gold.fact_contract_sla', N'Supplier scorecard', N'Power BI', N'Procurement', 63),
 ('gold.fact_contract_sla', N'Contract renewal forecast', N'Snowflake view', N'FP&A', 19),
 ('gold.fact_contract_sla', N'Vendor risk model', N'Databricks notebook', N'Risk', 14),
 ('gold.fact_contract_sla', N'Quarterly supplier review', N'Excel export', N'Procurement', 11),
 ('gold.fact_contract_sla', N'SLA breach alerts', N'Logic App', N'Procurement', 8),
 ('gold.dim_vendor', N'Spend report', N'Power BI', N'Finance Analytics', 184),
 ('gold.dim_vendor', N'Vendor onboarding app', N'Power App', N'Procurement', 37),
 ('report.spend_monthly', N'Monthly finance pack', N'PDF subscription', N'Finance', 46)
) u(qn, asset, atype, owner, users) JOIN dt.dataset_profile d ON d.qualified_name = u.qn;

INSERT INTO dt.dataset_change (dataset_id, changed_at, summary)
SELECT d.id, c.at, c.summary FROM (VALUES
 ('gold.fact_vendor_spend', CAST('2026-10-21T03:00:00' AS DATETIME2(3)), N'Added tax_amount'),
 ('gold.fact_vendor_spend', CAST('2026-10-02T03:00:00' AS DATETIME2(3)), N'Changed currency rule'),
 ('gold.fact_vendor_spend', CAST('2026-09-15T03:00:00' AS DATETIME2(3)), N'Owner confirmed'),
 ('gold.fact_contract_sla', CAST('2026-10-28T03:00:00' AS DATETIME2(3)), N'Proposed: remove sla_band'),
 ('gold.dim_vendor', CAST('2026-09-30T03:00:00' AS DATETIME2(3)), N'Added payment_terms')
) c(qn, at, summary) JOIN dt.dataset_profile d ON d.qualified_name = c.qn;
