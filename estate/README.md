# Synthetic monitored data estate (local)

Local stand-in for the Snowflake / Azure SQL / ADLS sources the quality engine scans. All data is synthetic.

* `sql/01_estate.sql` — run by db-init with sqlcmd as `sa` (`-v DT_ESTATE_PASSWORD=...`). Idempotent: creates database
  `DataTrustEstate`, the read-only login/user `dt_scanner` (`db_datareader`, writes denied), schemas `fin`, `proc`,
  `cust`, and re-creates the tables with deterministic data.
* `files/generate_files.py <dir>` — writes `vendor/vendor_files.csv` (+ `.parquet` when pandas/pyarrow are present).
  The quality-engine container runs it at start when `ESTATE_FILES` is empty.

| Table / file | Dataset (catalogue) | Rows | Seeded problems |
|---|---|---|---|
| `fin.fact_vendor_spend` | gold.fact_vendor_spend | 5,000 | total is 0.34% below `fin.sap_ledger_totals` |
| `fin.sap_ledger_totals` | (SAP system of record) | per company/period | |
| `fin.sap_invoice_line` | silver.sap_invoice_line | 5,000 | latest batch loaded 3 h 12 min ago (SLA 2 h) |
| `fin.dim_cost_centre` | gold.dim_cost_centre | 180 | 6 missing names |
| `fin.spend_monthly` (view) | report.spend_monthly | ~ | |
| `proc.dim_vendor` | gold.dim_vendor | 1,200 | 14 duplicate tax IDs |
| `proc.oracle_po_line` | silver.oracle_po_line | 3,000 | 22 invalid currency codes |
| `proc.fact_contract_sla` / `proc.contract_register` | gold.fact_contract_sla | 640 / 640 | 5 SLA % above 100 |
| `cust.dim_customer` | gold.dim_customer | 2,000 | 9 malformed emails (personal data) |
| `vendor/vendor_files.csv` | bronze.vendor_files | 600 | 3 rows without vendor ID |

Freshness stays stable however long the stack runs: tables store `load_age_min` and expose `loaded_at` as a
non-persisted computed column (`SYSUTCDATETIME() - load_age_min`).
