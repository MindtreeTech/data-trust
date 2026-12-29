-- Synthetic seed (dev/local only): quality rules, a week of check runs and 120 days of daily scores.
-- The latest runs reproduce the Finance scorecard's failing checks (screen 2). Rule keys match
-- quality-rules/**/*.yml where the same check exists, so engine results continue the seeded history.

DECLARE @rule TABLE (qn VARCHAR(256), rule_key VARCHAR(200), name NVARCHAR(200), dim VARCHAR(20), sev VARCHAR(10),
    expectation VARCHAR(100), config NVARCHAR(400), blocks BIT, fails BIT, failed BIGINT, total BIGINT,
    result_text NVARCHAR(400), observed NVARCHAR(100), expected NVARCHAR(100), offset_min INT);

INSERT INTO @rule VALUES
 ('gold.fact_vendor_spend', 'fin.vendor_spend.invoice_id_not_null', N'Invoice ID is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', N'{"column":"invoice_id"}', 1, 0, NULL, NULL, NULL, NULL, NULL, 14),
 ('gold.fact_vendor_spend', 'fin.vendor_spend.total_matches_ledger', N'Total matches SAP ledger', 'ACCURACY', 'CRITICAL', 'reconcile_sum', N'{"column":"amount","reference_table":"fin.sap_ledger_totals","reference_column":"amount","tolerance_pct":0.1}', 0, 1, NULL, NULL, N'0.34% difference', N'0.34%', N'<= 0.10%', 12),
 ('gold.fact_vendor_spend', 'fin.vendor_spend.loaded_within_2h', N'Loaded within 2 hours', 'TIMELINESS', 'CRITICAL', 'freshness_within_hours', N'{"column":"loaded_at","hours":2}', 0, 0, NULL, NULL, NULL, NULL, NULL, 15),
 ('gold.fact_vendor_spend', 'fin.vendor_spend.invoice_line_unique', N'Invoice line is unique', 'UNIQUENESS', 'MEDIUM', 'expect_compound_columns_to_be_unique', N'{"column_list":["invoice_id","invoice_line_no"]}', 0, 0, NULL, NULL, NULL, NULL, NULL, 16),
 ('gold.fact_vendor_spend', 'fin.vendor_spend.amount_in_range', N'Amount is in range', 'VALIDITY', 'MEDIUM', 'expect_column_values_to_be_between', N'{"column":"amount","min_value":-1000000,"max_value":10000000}', 0, 0, NULL, NULL, NULL, NULL, NULL, 17),
 ('gold.dim_vendor', 'proc.vendor.vendor_id_unique', N'Vendor ID is unique', 'UNIQUENESS', 'CRITICAL', 'expect_column_values_to_be_unique', N'{"column":"vendor_id"}', 1, 0, NULL, NULL, NULL, NULL, NULL, 41),
 ('gold.dim_vendor', 'proc.vendor.tax_id_unique', N'Tax ID is unique', 'UNIQUENESS', 'CRITICAL', 'expect_column_values_to_be_unique', N'{"column":"tax_id"}', 0, 1, 14, 18240, N'14 duplicates', N'14', N'0', 40),
 ('gold.dim_vendor', 'proc.vendor.name_filled', N'Vendor name is filled', 'COMPLETENESS', 'MEDIUM', 'expect_column_values_to_not_be_null', N'{"column":"vendor_name"}', 0, 0, NULL, NULL, NULL, NULL, NULL, 42),
 ('gold.dim_vendor', 'proc.vendor.country_valid', N'Supplier region is valid', 'VALIDITY', 'LOW', 'expect_column_values_to_be_in_set', N'{"column":"supplier_region"}', 0, 0, NULL, NULL, NULL, NULL, NULL, 43),
 ('silver.invoice_line', 'fin.invoice_line.late_data_under_2_hours', N'Late data under 2 hours', 'TIMELINESS', 'CRITICAL', 'freshness_within_hours', N'{"column":"loaded_at","hours":2}', 1, 1, NULL, NULL, N'3 h 12 min', N'192 min', N'<= 120 min', 25),
 ('silver.invoice_line', 'fin.invoice_line.amount_not_null', N'Amount is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', N'{"column":"amount"}', 1, 0, NULL, NULL, NULL, NULL, NULL, 26),
 ('silver.invoice_line', 'fin.invoice_line.row_count_matches_source', N'Row count matches source', 'COMPLETENESS', 'MEDIUM', 'row_count_matches_source', N'{"reference_table":"fin.invoice_source_counts"}', 0, 0, NULL, NULL, NULL, NULL, NULL, 27),
 ('silver.sap_invoice_line', 'fin.sap_invoice_line.vendor_id_not_null', N'Vendor ID is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', N'{"column":"lifnr"}', 1, 0, NULL, NULL, NULL, NULL, NULL, 56),
 ('silver.sap_invoice_line', 'fin.sap_invoice_line.invoice_line_unique', N'Invoice line is unique', 'UNIQUENESS', 'CRITICAL', 'expect_compound_columns_to_be_unique', N'{"column_list":["bukrs","belnr","buzei"]}', 0, 0, NULL, NULL, NULL, NULL, NULL, 57),
 ('silver.sap_invoice_line', 'fin.sap_invoice_line.currency_valid', N'Valid currency code', 'VALIDITY', 'MEDIUM', 'expect_column_values_to_be_in_set', N'{"column":"waers","value_set":["AUD","NZD","USD","EUR","GBP"]}', 0, 1, 22, 1204551, N'22 rows', N'22', N'0', 55),
 ('gold.dim_cost_centre', 'fin.cost_centre.code_unique', N'Cost centre code is unique', 'UNIQUENESS', 'CRITICAL', 'expect_column_values_to_be_unique', N'{"column":"cost_centre_code"}', 1, 0, NULL, NULL, NULL, NULL, NULL, 70),
 ('gold.dim_cost_centre', 'fin.cost_centre.name_filled', N'Cost centre name is filled', 'COMPLETENESS', 'MEDIUM', 'expect_column_values_to_not_be_null', N'{"column":"cost_centre_name"}', 0, 0, NULL, NULL, NULL, NULL, NULL, 71),
 ('bronze.vendor_files', 'proc.vendor_files.vendor_id_present', N'Vendor ID is present', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', N'{"column":"vendor_id"}', 1, 1, 312, 4410, N'312 rows missing vendor ID', N'312', N'0', 30),
 ('bronze.vendor_files', 'proc.vendor_files.has_rows', N'File has rows', 'COMPLETENESS', 'MEDIUM', 'expect_table_row_count_to_be_between', N'{"min_value":1}', 0, 0, NULL, NULL, NULL, NULL, NULL, 31),
 ('bronze.vendor_files', 'proc.vendor_files.bsb_six_digits', N'BSB has six digits', 'VALIDITY', 'MEDIUM', 'expect_column_values_to_match_regex', N'{"column":"bsb","regex":"^[0-9]{6}$"}', 0, 1, 180, 4410, N'180 rows', N'180', N'0', 35);

-- Generic rules for every other dataset.
INSERT INTO @rule
SELECT d.qualified_name,
       CONCAT(LOWER(d.domain_code), '.', SUBSTRING(d.qualified_name, CHARINDEX('.', d.qualified_name) + 1, 200), '.', t.suffix),
       t.name, t.dim, t.sev, t.expectation, N'{}',
       CASE WHEN t.suffix = 'key_not_null' AND d.layer = 'gold' THEN 1 ELSE 0 END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN 1 ELSE 0 END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN 90 + s.n * 7 END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN 20000 + s.n * 1000 END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN CONCAT(90 + s.n * 7, N' rows') END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN CONCAT(90 + s.n * 7, N'') END,
       CASE WHEN t.suffix = 'values_valid' AND s.score < 85 AND d.domain_code <> 'FIN' THEN N'0' END,
       60 + s.n * 3 + t.ord
FROM dt.dataset_profile d
JOIN dt.dev_seed_dataset s ON s.qualified_name = d.qualified_name
CROSS JOIN (VALUES
    (1, 'key_not_null', N'Business key is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null'),
    (2, 'loaded_on_time', N'Loaded on time', 'TIMELINESS', 'MEDIUM', 'freshness_within_hours'),
    (3, 'key_unique', N'Business key is unique', 'UNIQUENESS', 'MEDIUM', 'expect_column_values_to_be_unique'),
    (4, 'values_valid', N'Values are valid', 'VALIDITY', 'LOW', 'expect_column_values_to_be_in_set'),
    (5, 'total_matches_source', N'Total matches source', 'ACCURACY', 'MEDIUM', 'reconcile_sum')
) t(ord, suffix, name, dim, sev, expectation)
WHERE d.qualified_name NOT IN (SELECT DISTINCT qn FROM @rule)
  AND (t.suffix <> 'total_matches_source' OR d.layer = 'gold');

INSERT INTO dt.quality_rule (rule_key, version, dataset_id, name, dimension, severity, expectation_type, config_json,
    git_path, git_commit, reviewed_by, active, blocks_publication, created_at)
SELECT r.rule_key, 1, d.id, r.name, r.dim, r.sev, r.expectation, r.config,
       CONCAT('quality-rules/', CASE d.domain_code WHEN 'FIN' THEN 'finance' WHEN 'PROC' THEN 'procurement'
              WHEN 'CUST' THEN 'customer' ELSE 'people' END, '/', SUBSTRING(d.qualified_name, CHARINDEX('.', d.qualified_name) + 1, 200), '.yml'),
       'a1c9e07', CASE d.domain_code WHEN 'FIN' THEN 'f.owner' WHEN 'PROC' THEN 'p.owner' WHEN 'CUST' THEN 'c.owner' ELSE 'h.owner' END,
       1, r.blocks, DATEADD(day, -150, SYSUTCDATETIME())
FROM @rule r JOIN dt.dataset_profile d ON d.qualified_name = r.qn;

-- An older, inactive version of a rule (rules are versioned; screen 3 "Changed currency rule 2 Oct").
INSERT INTO dt.quality_rule (rule_key, version, dataset_id, name, dimension, severity, expectation_type, config_json,
    git_path, git_commit, reviewed_by, active, blocks_publication, created_at)
SELECT 'fin.sap_invoice_line.currency_valid', 0, d.id, N'Valid currency code', 'VALIDITY', 'LOW',
       'expect_column_values_to_be_in_set', N'{"column":"waers","value_set":["AUD","USD"]}',
       'quality-rules/finance/sap_invoice_line.yml', '7f3b21d', 'f.owner', 0, 0, CAST('2026-06-01T00:00:00' AS DATETIME2(3))
FROM dt.dataset_profile d WHERE d.qualified_name = 'silver.sap_invoice_line';

-- One run per rule per day for the last 7 days (k = 0 is today). Failing rules failed on the last two runs.
;WITH k AS (SELECT TOP (7) CAST(ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS INT) - 1 AS k FROM sys.all_objects),
runs AS (
    SELECT q.id AS rule_id, q.dataset_id, r.fails, r.failed, r.total, r.result_text, r.observed, r.expected,
           CASE WHEN r.fails = 1 AND k.k <= 1 THEN 'FAILED' ELSE 'PASSED' END AS status,
           DATEADD(minute, -(k.k * 1440 + r.offset_min), SYSUTCDATETIME()) AS finished
    FROM @rule r
    JOIN dt.quality_rule q ON q.rule_key = r.rule_key AND q.active = 1
    CROSS JOIN k)
INSERT INTO dt.check_run (run_id, rule_id, dataset_id, started_at, finished_at, status, observed_value, expected_value,
    failed_row_count, total_row_count, result_text, check_score, sample_expires_at)
SELECT CONCAT('seed-', CONVERT(VARCHAR(10), CAST(finished AS DATE), 23)), rule_id, dataset_id,
       DATEADD(second, -40, finished), finished, status,
       CASE WHEN status = 'FAILED' THEN observed ELSE NULL END,
       CASE WHEN status = 'FAILED' THEN expected ELSE NULL END,
       CASE WHEN status = 'FAILED' THEN failed WHEN total IS NOT NULL THEN 0 ELSE NULL END,
       total,
       CASE WHEN status = 'FAILED' THEN result_text ELSE N'Passed' END,
       CASE WHEN status = 'PASSED' THEN 100
            WHEN failed IS NOT NULL AND total > 0 THEN
                 CASE WHEN 100.0 * (1.0 - CAST(failed AS FLOAT) / total) < 0 THEN 0
                      ELSE ROUND(100.0 * (1.0 - CAST(failed AS FLOAT) / total), 1) END
            ELSE 0 END,
       CASE WHEN status = 'FAILED' AND failed IS NOT NULL THEN DATEADD(day, 30, finished) END
FROM runs;

-- Masked failure samples (personal columns already "***").
INSERT INTO dt.check_run_sample (check_run_id, sample_json, expires_at)
SELECT c.id,
       CASE q.rule_key
         WHEN 'proc.vendor.tax_id_unique' THEN N'[{"vendor_id":"V-10442","vendor_name":"Northwind Supplies","tax_id":"51 824 753 556","contact_email":"***"},{"vendor_id":"V-20917","vendor_name":"Northwind Supplies Pty","tax_id":"51 824 753 556","contact_email":"***"}]'
         WHEN 'fin.sap_invoice_line.currency_valid' THEN N'[{"belnr":"5100042211","buzei":2,"waers":"AU$"},{"belnr":"5100042388","buzei":1,"waers":"XXX"}]'
         ELSE N'[{"row":1,"value":null}]' END,
       c.sample_expires_at
FROM dt.check_run c JOIN dt.quality_rule q ON q.id = c.rule_id
WHERE c.sample_expires_at IS NOT NULL;

-- 120 days of daily scores (+ today). Today's overall equals the intended score exactly; dimension offsets
-- (+2, -1, +1, -2, -1 or their negation) have a zero weighted sum, so the weighted overall matches too.
;WITH n AS (SELECT TOP (121) CAST(ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS INT) - 1 AS k FROM sys.all_objects),
base AS (
    SELECT d.id, n.k, CASE WHEN s.n % 2 = 0 THEN 1 ELSE -1 END AS sg,
           CAST(s.score - 1.5 * n.k / 120.0
                + CASE WHEN n.k = 0 THEN 0 ELSE ((ABS(CHECKSUM(d.id, n.k)) % 13) - 6) / 10.0 END AS DECIMAL(7, 2)) AS v
    FROM dt.dataset_profile d JOIN dt.dev_seed_dataset s ON s.qualified_name = d.qualified_name CROSS JOIN n)
INSERT INTO dt.quality_score (dataset_id, score_date, completeness, accuracy, timeliness, uniqueness, validity, overall,
    checks_run, checks_passed, calculated_at)
SELECT id, CAST(DATEADD(day, -k, SYSUTCDATETIME()) AS DATE),
       CASE WHEN v + 2 * sg > 100 THEN 100 WHEN v + 2 * sg < 0 THEN 0 ELSE ROUND(v + 2 * sg, 1) END,
       CASE WHEN v - 1 * sg > 100 THEN 100 WHEN v - 1 * sg < 0 THEN 0 ELSE ROUND(v - 1 * sg, 1) END,
       CASE WHEN v + 1 * sg > 100 THEN 100 WHEN v + 1 * sg < 0 THEN 0 ELSE ROUND(v + 1 * sg, 1) END,
       CASE WHEN v - 2 * sg > 100 THEN 100 WHEN v - 2 * sg < 0 THEN 0 ELSE ROUND(v - 2 * sg, 1) END,
       CASE WHEN v - 1 * sg > 100 THEN 100 WHEN v - 1 * sg < 0 THEN 0 ELSE ROUND(v - 1 * sg, 1) END,
       CASE WHEN v > 100 THEN 100 ELSE ROUND(v, 1) END,
       4, CASE WHEN v >= 95 THEN 4 ELSE 3 END,
       SYSUTCDATETIME()
FROM base;
