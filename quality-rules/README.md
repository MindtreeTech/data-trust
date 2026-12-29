# DataTrust quality rules (rules as code)

One YAML file per dataset: `quality-rules/<domain>/<dataset>.yml`, validated against [`schema.json`](schema.json)
(docs/CONTRACT.md section 7). The quality engine syncs them to the portal (`POST /api/v1/rules/sync`) with the Git
commit, path and reviewer, so every rule shown in the portal points back to a reviewed file.

```yaml
dataset: gold.fact_vendor_spend                 # catalogue qualified name
source: { type: sql, database: estate, table: fin.fact_vendor_spend }   # or { type: file, path: vendor/x.csv }
owner_review: f.owner                           # data owner who approved the file (sent as reviewedBy)
mask_columns: [contact_email]                   # optional: *** in failure samples
hash_columns: [bank_bsb]                        # optional: sha256 prefix in failure samples
rules:
  - key: fin.vendor_spend.total_matches_ledger  # <domain>.<dataset>.<rule>; never reuse a key
    name: Total matches SAP ledger
    dimension: ACCURACY                         # COMPLETENESS | ACCURACY | TIMELINESS | UNIQUENESS | VALIDITY
    severity: CRITICAL                          # CRITICAL | MEDIUM | LOW
    blocks_publication: true                    # required on CRITICAL rules; only CRITICAL rules may block
    expectation: reconcile_sum                  # a GX 1.x expectation or a DataTrust custom check
    kwargs: { column: amount, reference_table: fin.sap_ledger_totals, reference_column: amount, tolerance_pct: 0.1 }
    tests:                                      # 'Quality rule' tests: must PASS on valid, FAIL on invalid
      valid:   { rows: [ { amount: 1000.0 } ], reference: [ { amount: 1000.5 } ] }
      invalid: { rows: [ { amount: 1000.0 } ], reference: [ { amount: 1003.4 } ] }
```

Expectations: `expect_column_values_to_not_be_null`, `expect_column_values_to_be_unique`,
`expect_compound_columns_to_be_unique`, `expect_column_values_to_be_in_set`, `expect_column_values_to_be_between`,
`expect_column_values_to_match_regex`, `expect_column_value_lengths_to_be_between`,
`expect_column_pair_values_a_to_be_greater_than_b`, `expect_table_row_count_to_be_between`, and the custom checks
`reconcile_sum`, `freshness_within_hours`, `row_count_matches_source` (see `quality-engine/README.md`).
Test rows may use relative times such as `now-3h12m`.

## How rules are reviewed

1. Change a rule in a branch; CI runs `dt-quality validate` (schema, unique keys, key prefix = folder) and
   `dt-quality test-rules` (each rule on its valid and invalid data) and the quality-engine pytest suite.
2. The **domain's data owner** approves the pull request (CODEOWNERS); data engineering reviews technical changes.
   Set `owner_review` to the approving owner.
3. On merge the engine syncs the rules: a changed config, severity or dimension creates a **new rule version**; rules
   removed from Git are deactivated. Scores and history stay linked to the version that produced them.
4. Severity drives the response (design section 4): CRITICAL → stop publication (if `blocks_publication`), incident,
   4 business hours; MEDIUM → quarantine and owner, 3 business days; LOW → owner backlog, 10 business days.
   Start with critical data and keep the number of low-value rules small.

Ownership (add to the repository's `.github/CODEOWNERS`; team names are placeholders):

```
/quality-rules/fin/    @datatrust/finance-data-owners  @datatrust/data-engineering
/quality-rules/proc/   @datatrust/procurement-data-owners  @datatrust/data-engineering
/quality-rules/cust/   @datatrust/customer-data-owners  @datatrust/data-engineering
/quality-rules/schema.json  @datatrust/data-office
```

## Current rules (synthetic estate, `estate/`)

| File | Dataset | Rules | Seeded failures (design Screen 2) |
|---|---|---|---|
| `fin/fact_vendor_spend.yml` | gold.fact_vendor_spend | 7 | Total matches SAP ledger — 0.34% difference (CRITICAL, blocks) |
| `fin/sap_invoice_line.yml` | silver.sap_invoice_line | 5 | Late data under 2 hours — 3 h 12 min (CRITICAL) |
| `fin/dim_cost_centre.yml` | gold.dim_cost_centre | 3 | 6 missing names (LOW) |
| `fin/spend_monthly.yml` | report.spend_monthly | 3 | – |
| `proc/dim_vendor.yml` | gold.dim_vendor | 6 | Tax ID is unique — 14 duplicates (CRITICAL, blocks) |
| `proc/oracle_po_line.yml` | silver.oracle_po_line | 5 | Valid currency code — 22 rows (MEDIUM) |
| `proc/fact_contract_sla.yml` | gold.fact_contract_sla | 5 | 5 SLA % above 100 (LOW) |
| `proc/vendor_files.yml` | bronze.vendor_files | 5 | 3 rows without vendor ID (MEDIUM) |
| `cust/dim_customer.yml` | gold.dim_customer | 5 | 9 malformed emails (MEDIUM, samples masked) |

44 rules: COMPLETENESS 11, ACCURACY 3, TIMELINESS 7, UNIQUENESS 9, VALIDITY 14; CRITICAL 11 (8 block publication),
MEDIUM 19, LOW 14.
