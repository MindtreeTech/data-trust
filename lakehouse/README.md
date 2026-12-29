# DataTrust lakehouse (`datatrust_lakehouse`, console `dt-lakehouse`)

Bronze → Silver → Gold Delta jobs for the metadata lakehouse (design section 6, docs/CONTRACT.md section 8).

| Layer | Table | Source / grain |
|---|---|---|
| Bronze | `check_results` | engine JSONL `${LAKE_ROOT}/bronze/check_results/run_date=*/<runId>.jsonl`; append-only, idempotent on (`run_id`,`rule_key`); failure samples are **counted, not copied** |
| Bronze | `portal_snapshot` | read-only JDBC pull of `dt.dataset_profile`, `data_issue`, `certification_event`, `quality_rule`, `quality_score`, `domain`, `person` (id/name/team only) as change rows (`op` U/D, `payload_json`, `payload_hash`) |
| Silver | `check_result` | one row per (`run_id`,`rule_key`), linked to `dataset_id` via `qualified_name`, `check_score` recomputed per contract, samples dropped |
| Silver | `dataset_profile`, `data_issue`, `certification_event`, `quality_rule`, `quality_score`, `domain`, `person` | current state of each portal entity |
| Gold | `fact_check_run` | one row per check execution |
| Gold | `fact_dataset_score` | one row per dataset per day: latest run of each active rule → dimension means → weighted overall (25/30/20/15/10) |
| Gold | `fact_data_issue` | one row per issue, `resolution_hours`, `is_open`, `past_sla` |
| Gold | `fact_certification` | one row per certification event |
| Gold | `dim_date`, `dim_dataset` (SCD2: `valid_from`, `valid_to` NULL = current, `is_current`), `dim_rule`, `dim_owner`, `dim_domain` | |
| Gold | `platform_checks` | coverage, freshness, consistency (append, one row per check per run) |

Platform self-checks: **coverage** (every CERTIFIED dataset has an active CRITICAL rule → else "Suspend certification"),
**freshness** (latest engine result newer than `PLATFORM_FRESHNESS_HOURS`, default 3 → else "Alert the data engineer"),
**consistency** (Gold daily overall vs `dt.quality_score.overall` within `PLATFORM_CONSISTENCY_TOLERANCE` = 0.5 →
else "Report to the data office").

Retention: Delta `logRetentionDuration = 730 days`, `deletedFileRetentionDuration = 7 days` on every table; Bronze
rows older than 2 years are deleted, then `VACUUM … RETAIN 168 HOURS`; engine landing folders (which hold masked
samples) are removed after 30 days. Runs with `--retention` and once a day in the loop. On Azure the landing path
should also have a storage lifecycle rule (30 days).

Storage: local → path-based Delta at `${LAKE_ROOT}/<layer>/tables/<table>`; Databricks (`DATABRICKS_RUNTIME_VERSION`
set or `LAKEHOUSE_MODE=databricks`) → Unity Catalog `<LAKEHOUSE_CATALOG>.<layer>.<table>` (schemas created if missing).

Portal DB access: local `DT_DB_HOST/DT_DB_PORT/DT_DB_NAME`, user `DT_LAKE_DB_USER`/`DT_LAKE_DB_PASSWORD` (read-only
`dt_lake`); Databricks `DT_DB_AUTH=service-credential` — an Entra access token for Azure SQL from the Unity Catalog
service credential `SERVICE_CREDENTIAL` (`dt-<env>-lakehouse`), passed as the JDBC `accessToken`.

Publication guard: `dt-lakehouse publish-check gold.fact_vendor_spend` exits 3 while
`${LAKE_ROOT}/control/blocked/<dataset>.json` exists (written by the quality engine); publish steps call it before
writing to Gold.

```bash
pip install -e .[dev]
pytest                                  # transform tests on a local SparkSession (SQL VALUES, no Python workers)
dt-lakehouse run --once                 # needs Delta jars: SPARK_JARS_DIR or spark.jars.packages download
dt-lakehouse run --once --stage gold,checks --retention
```

Tests cover the transforms (Bronze parse/idempotency, snapshot change rows, Silver linking and scoring, Gold score
logic incl. a plain-Python reconciliation of scores against raw results, SCD2, issue measures, platform checks). The
Delta read/write layer (`tables.py`) is thin and runs in the container / on Databricks; on Windows it would need
Hadoop winutils, so it is not part of the unit tests.

Docker: build context is this folder — `docker build -t datatrust-lakehouse lakehouse`.
