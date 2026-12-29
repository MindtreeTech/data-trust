# DataTrust quality engine (`datatrust_quality`, console `dt-quality`)

Runs the rules in `../quality-rules` against the monitored estate and reports to the DataTrust API
(docs/CONTRACT.md sections 6 and 7).

One cycle (every `ENGINE_INTERVAL_SECONDS`, or `--once`):

1. load `quality-rules/**/*.yml`, validate against `quality-rules/schema.json` (plus unique keys/datasets, key prefix = domain folder)
2. `POST /api/v1/rules/sync` (`gitCommit` from `GIT_COMMIT` or `git rev-parse`), then `GET /api/v1/rules` for active versions (best effort; `ruleVersion` is `null` if unavailable)
3. read each dataset once, run its rules:
   * Great Expectations 1.x expectations on an **ephemeral** context (pandas locally, Spark with `ENGINE_MODE=databricks`)
   * DataTrust custom checks: `reconcile_sum`, `freshness_within_hours`, `row_count_matches_source`
4. mask failing samples (max 20 rows; `mask_columns` and personal-looking columns → `***`, `hash_columns` → `sha256:` prefix)
5. `POST /api/v1/check-runs`; write every result as a JSON line to `${LAKE_ROOT}/bronze/check_results/run_date=YYYY-MM-DD/<runId>.jsonl`
6. for each dataset in `blockPublication` write `${LAKE_ROOT}/control/blocked/<dataset>.json`; remove it once all the dataset's
   `blocks_publication` rules pass

A rule that cannot run (missing table/column) is reported as `ERROR` (score 0); one bad rule never stops the run. If the
backend is down the engine retries with exponential backoff (`ENGINE_STARTUP_TIMEOUT_SECONDS`, default 600) and, if
posting finally fails, still writes Bronze with `"posted": false`.

## Custom checks

| expectation | kwargs | observed / expected | result text |
|---|---|---|---|
| `reconcile_sum` | `column`, `reference_table`, `reference_column`, `tolerance_pct` | sum vs reference sum; fails when `abs(diff)/abs(reference)*100 > tolerance_pct` | `0.34% difference` |
| `freshness_within_hours` | `column`, `max_hours` | age of `max(column)` in hours (naive timestamps are UTC) | `3 h 12 min` |
| `row_count_matches_source` | `source_table`, `tolerance_pct` (default 0) | row counts; failed rows = difference (so it scores partially) | `95 rows vs 100 in source` |

GX result texts: uniqueness → `14 duplicates` (distinct duplicated values), not-null → `N missing`, others → `N rows`.

## Auth

* `ENGINE_AUTH=dev` (default when `ENGINE_MODE=local`): `POST /api/v1/auth/dev-token {"persona":"pipeline"}`, cached until expiry, refreshed on 401
* `ENGINE_AUTH=service-credential` (default when `ENGINE_MODE=databricks`): the managed identity behind the Unity Catalog
  **service credential** `SERVICE_CREDENTIAL` (`dt-<env>-quality`, set by the bundle), via
  `dbutils.credentials.getServiceCredentialsProvider("dt-<env>-quality").get_token("<api_audience>/.default")`.
  No client secret is involved; the Entra app role `Pipeline` is assigned to that identity.
* `ENGINE_AUTH=msi` (any other Azure host, e.g. Container Apps): `DefaultAzureCredential` (user-assigned identity via
  `AZURE_CLIENT_ID`) token for `ENTRA_API_AUDIENCE/.default`

## Settings

`ENGINE_MODE` (local|databricks), `DT_API_URL`, `DT_API_PREFIX` (`/api/v1`), `DT_DB_HOST`, `DT_DB_PORT`, `DT_ESTATE_DB`,
`DT_ESTATE_USER`, `DT_ESTATE_PASSWORD`, `ESTATE_FILES`, `ESTATE_CATALOG` (databricks: UC catalog of the monitored tables),
`LAKE_ROOT`, `RULES_DIR`, `ENGINE_INTERVAL_SECONDS`, `GIT_COMMIT`, `ENGINE_AUTH`, `ENTRA_API_AUDIENCE`, `SERVICE_CREDENTIAL`,
`AZURE_CLIENT_ID`, `LOG_LEVEL`.

## Commands

```bash
pip install -e .[dev]
pytest                      # unit + 'quality rule' tests (each rule on valid and invalid data) + engine cycle on sqlite
dt-quality validate         # CI: schema validation
dt-quality test-rules       # CI: every rule against its YAML test data
dt-quality run --once --dry-run   # local run without the API
```

Docker: build context is the repository root — `docker build -f quality-engine/Dockerfile .`.
