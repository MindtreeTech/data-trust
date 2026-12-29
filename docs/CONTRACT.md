# DataTrust: integration contract

Every module builds against this file. Source design: `D:\mindtree\DataTrust_Design_Document.pdf` (Solution Design
Document, Draft 1.0). If a module must change something here, change this file too.

## 0. Repository layout

| Folder | What | Tech |
|---|---|---|
| `backend/` | Modular monolith: catalogue, quality, lineage, issues, workflow, integration | Java 25, Spring Boot, Spring Security (OAuth2 resource server), Spring Data JDBC/JPA, Flyway, springdoc-openapi, Maven wrapper |
| `web/` | Portal: 5 screens + admin | Angular (current), standalone components, signals, lazy routes, Angular Material, AG Grid, ECharts, Cytoscape.js, MSAL |
| `quality-engine/` | Runs rules-as-code against the monitored estate, posts results, writes Bronze | Python 3.12, Great Expectations 1.x, pandas (local) / Spark (Databricks), SQLAlchemy |
| `quality-rules/` | Rules as code (YAML), one file per dataset, reviewed in Git | YAML + JSON Schema |
| `lakehouse/` | Bronze → Silver → Gold Delta jobs, reporting model, reconciliation | PySpark 4 + Delta Lake, Databricks Asset Bundle |
| `estate/` | Synthetic "monitored data estate" used locally (SQL scripts + files) | SQL Server, CSV/Parquet |
| `powerbi/` | Data office report model notes and DAX | not runnable locally |
| `infra/` | Terraform (bootstrap, platform, databricks) + scripts | Terraform, azurerm 4.x |
| `.github/workflows/` | ci, infra, deploy-apps, env-power, destroy-dev | GitHub Actions + OIDC |
| `docker-compose.yml` | Local stack | |

## 1. Local stand-ins for the Azure design

| Production (design) | Local | Switch |
|---|---|---|
| Front Door + WAF + APIM | `web` nginx serves Angular and proxies `/api` → `backend:8080` | |
| Container Apps (Spring Boot) | `backend` container | |
| Azure SQL (workflow, scores) | `sqlserver` (SQL Server 2022), database `DataTrust`, schemas `dt` (app) and `audit` | |
| Microsoft Purview (metadata, lineage) | Seed catalogue loaded by Flyway seed migrations | `CATALOG_SOURCE=seed` \| `purview` |
| Azure AI Search (catalogue index) | SQL search over `dt.dataset_profile` (+ columns, glossary) | `SEARCH_MODE=sql` \| `azure` |
| Event Grid (quality events) | Rows in `dt.outbox_event` (status SENT immediately in log mode) | `EVENTS_MODE=log` \| `eventgrid` |
| ServiceNow, Teams | Rows in `dt.integration_message`, visible on the Admin screen | `INTEGRATION_MODE=log` \| `live` |
| Databricks + Great Expectations | `quality-engine` container (GX with pandas + SQL datasources) | `ENGINE_MODE=local` \| `databricks` |
| Snowflake, Azure SQL, ADLS sources | `estate` database `DataTrustEstate` on the same SQL Server + files in `/data/estate` | |
| ADLS Gen2 Delta lakehouse | `lakehouse` container, Delta tables under `/data/lake/{bronze,silver,gold}` | |
| Entra ID | `AUTH_MODE=dev`: backend issues HS256 JWTs for seeded personas; `AUTH_MODE=entra`: validates Entra tokens | |
| Managed identity for pipelines | Dev token for persona `pipeline` (role `Pipeline`) | |

All timestamps are UTC ISO-8601 in the API. Business hours for SLA: Mon–Fri 09:00–17:00 in `BUSINESS_TZ`
(default `Australia/Sydney`; prod is Australia East).

## 2. Ports (docker-compose)

| Service | Host port | Internal |
|---|---|---|
| web | 4200 | web:80 |
| backend | 8080 | backend:8080 (OpenAPI UI at `/swagger-ui.html`, spec at `/v3/api-docs`, health `/actuator/health`) |
| sqlserver | 1433 | sqlserver:1433 |
| quality-engine | – | runs every `ENGINE_INTERVAL_SECONDS` |
| lakehouse | – | runs every `LAKEHOUSE_INTERVAL_SECONDS` |

## 3. Environment variables (defaults in docker-compose.yml)

| Variable | Default | Used by |
|---|---|---|
| `MSSQL_SA_PASSWORD` | `DtLocal#Sa2026` | sqlserver, db-init |
| `DT_DB_HOST` / `DT_DB_PORT` / `DT_DB_NAME` | `sqlserver` / `1433` / `DataTrust` | backend, lakehouse |
| `DT_DB_USER` / `DT_DB_PASSWORD` | `dt_app` / `DtLocal#App2026` | backend (Flyway runs as this user; it owns schemas `dt`, `audit`) |
| `DT_ESTATE_DB` / `DT_ESTATE_USER` / `DT_ESTATE_PASSWORD` | `DataTrustEstate` / `dt_scanner` / `DtLocal#Scan2026` | quality-engine (read-only, per design) |
| `DT_LAKE_DB_USER` / `DT_LAKE_DB_PASSWORD` | `dt_lake` / `DtLocal#Lake2026` | lakehouse (read-only on `dt`) |
| `AUTH_MODE` | `dev` | backend, web runtime config |
| `JWT_DEV_SECRET` | `local-dev-only-change-me-32-bytes-min!!` | backend |
| `ENTRA_TENANT_ID` / `ENTRA_API_AUDIENCE` / `ENTRA_CLIENT_ID` | empty | backend, web |
| `CATALOG_SOURCE` / `SEARCH_MODE` / `EVENTS_MODE` / `INTEGRATION_MODE` | `seed` / `sql` / `log` / `log` | backend |
| `PURVIEW_ENDPOINT`, `SEARCH_ENDPOINT`, `SEARCH_INDEX`, `EVENTGRID_ENDPOINT`, `SERVICENOW_URL`, `TEAMS_WEBHOOK_URL` | empty | backend (Azure); credentials come from managed identity / Key Vault references |
| `BUSINESS_TZ` | `Australia/Sydney` | backend |
| `DT_API_URL` | `http://backend:8080` | quality-engine |
| `ENGINE_INTERVAL_SECONDS` / `LAKEHOUSE_INTERVAL_SECONDS` | `300` / `600` | quality-engine / lakehouse |
| `LAKE_ROOT` / `ESTATE_FILES` | `/data/lake` / `/data/estate` | quality-engine, lakehouse |

## 4. Roles and personas

App roles (Entra app roles in prod, JWT `roles` claim in both modes):
`DataConsumer`, `DataOwner`, `DataSteward`, `DataEngineer`, `DataOfficeLead`, `Admin`, `Pipeline`.

Dev personas (`GET /api/v1/auth/dev-personas`, `POST /api/v1/auth/dev-token {"persona":"steward"}` → `{"token":"…","expiresAt":"…"}`;
these two endpoints exist only when `AUTH_MODE=dev`):

| persona | name | roles | domains |
|---|---|---|---|
| `consumer` | L. Analyst | DataConsumer | all |
| `owner` | Finance Data (F. Owner) | DataOwner, DataConsumer | FIN |
| `owner2` | Procurement (P. Owner) | DataOwner, DataConsumer | PROC |
| `steward` | S. Steward · Data Office | DataSteward, DataOfficeLead, DataConsumer | all |
| `engineer` | Data Engineering (D. Engineer) | DataEngineer, DataConsumer | all |
| `admin` | Platform Admin | Admin + all of the above | all |
| `pipeline` | quality-engine | Pipeline | all |

JWT claims: `sub` (person id, e.g. `p-steward`), `name`, `roles` (array), `domains` (array of domain codes or `["*"]`).
Entra mode: `oid` → person via `dt.person.entra_oid`; groups/roles from token.

Visibility: a user sees datasets whose domain is in their `domains` claim (or `*`). Datasets with classification
`RESTRICTED` are visible only to the domain owner, stewards and admins. Personal data values are never returned;
column classifications are.

## 5. Database (Azure SQL / SQL Server), schema `dt` unless noted. Flyway owns it (`backend/src/main/resources/db/migration`).
Seed data is in `db/seed` (Flyway location added only for profile `local`/`AUTH_MODE=dev`).

| Table | Key columns / rules |
|---|---|
| `domain` | `code` PK (FIN, PROC, CUST, PPL), `name`, `owner_person_id`, `score_target` (default 95) |
| `person` | `id` PK (`p-…`), `display_name`, `email`, `team`, `entra_oid` |
| `dataset_profile` | `id` PK (UUID string), `purview_guid`, `qualified_name` UNIQUE (e.g. `gold.fact_vendor_spend`), `name`, `description`, `domain_code`, `owner_person_id` NOT NULL, `steward_person_id` NOT NULL, `owner_team`, `source_system` (Snowflake, Azure SQL, ADLS, Databricks, Power BI), `layer` (bronze/silver/gold/report/source), `asset_type` (table, view, file, report), `classification` (PUBLIC, INTERNAL, CONFIDENTIAL, RESTRICTED), `row_count`, `last_load_at`, `freshness_sla_hours`, `certification_status` (CERTIFIED, IN_REVIEW, NOT_CERTIFIED, SUSPENDED), `certified_at`, `certified_by`, `certification_expires_at`, `updated_at` |
| `dataset_column` | `dataset_id`, `name`, `data_type`, `description`, `classification`, `is_personal` |
| `glossary_term` | `id`, `term`, `definition`, `domain_code`, `steward_person_id`, linked datasets via `glossary_term_dataset` |
| `lineage_node` / `lineage_edge` | cache of Purview lineage: node `id`, `name`, `node_type` (source, job, dataset, report), `subtitle`, `dataset_id` nullable; edge `from_node_id`, `to_node_id` |
| `downstream_usage` | `dataset_id`, `asset_name`, `asset_type`, `owner_team`, `users_30d` (for change impact) |
| `dataset_change` | `dataset_id`, `changed_at`, `summary` |
| `quality_rule` | `id`, `rule_key` (e.g. `fin.vendor_spend.total_matches_ledger`), `version` int, `dataset_id`, `name`, `dimension` (COMPLETENESS, ACCURACY, TIMELINESS, UNIQUENESS, VALIDITY), `severity` (CRITICAL, MEDIUM, LOW), `expectation_type`, `config_json`, `git_path`, `git_commit`, `reviewed_by`, `active`, `blocks_publication` bit. UNIQUE (`rule_key`,`version`). New version = new row; previous version `active=0` |
| `check_run` | **append-only** (INSTEAD OF UPDATE/DELETE trigger raises error): `id` bigint identity, `run_id` (engine batch id), `rule_id`, `dataset_id`, `started_at`, `finished_at`, `status` (PASSED, FAILED, ERROR), `observed_value`, `expected_value`, `failed_row_count`, `total_row_count`, `result_text`, `check_score` (0–100), `masked_sample_json` (max 20 rows, masked), `sample_expires_at` (= finished_at + 30 days; nightly job nulls `masked_sample_json` after expiry — the one permitted update, done via a separate `check_run_sample` table instead: samples live in `check_run_sample` so `check_run` stays strictly append-only) |
| `check_run_sample` | `check_run_id`, `sample_json`, `expires_at`; purged after 30 days |
| `quality_score` | `dataset_id`, `score_date`, `completeness`, `accuracy`, `timeliness`, `uniqueness`, `validity` (nullable when no checks), `overall`, `checks_run`, `checks_passed`, `calculated_at`. PK (`dataset_id`,`score_date`). Calculated, never edited by users |
| `data_issue` | `id` (`DQ-1042` style, from sequence), `title`, `description`, `dataset_id`, `severity`, `status` (OPEN, ASSIGNED, INVESTIGATING, FIX_IN_TEST, WAITING_ON_SOURCE, RESOLVED, CLOSED), `owner_person_id`, `assignee_person_id`, `created_by`, `created_at`, `sla_due_at`, `resolved_at`, `root_cause` (required to resolve CRITICAL), `origin` (CHECK, MANUAL), `check_run_id`, `servicenow_ref` |
| `issue_event` | history: `issue_id`, `at`, `actor`, `from_status`, `to_status`, `note` |
| `approval_request` | `id` (`AR-…`), `request_type` (ACCESS, CERTIFICATION, SCHEMA_CHANGE), `dataset_id`, `requested_by`, `requested_at`, `summary` (e.g. "analyst role", "remove column"), `detail_json` (role, change, downstream count, owners notified, tests status, planned release, rollback), `risk` (LOW, MEDIUM, HIGH), `status` (PENDING, APPROVED, REJECTED, INFO_REQUESTED), `approver_person_id`, `decided_at`, `decision_reason`. CHECK `approver_person_id <> requested_by` |
| `certification_event` | `dataset_id`, `at`, `event` (CERTIFIED, SUSPENDED, RESTORED, EXPIRED, REVOKED), `actor`, `reason`, `score_30d` |
| `outbox_event` | Event Grid CloudEvents: `id`, `type` (e.g. `DataTrust.Quality.CheckFailed`), `subject`, `data_json`, `created_at`, `status` |
| `integration_message` | `id`, `channel` (SERVICENOW, TEAMS), `subject`, `payload_json`, `status`, `external_ref`, `created_at` |
| `audit.audit_log` | `at`, `actor`, `action`, `entity`, `entity_id`, `detail_json` (approvals, certification, rule sync, role-sensitive reads) |

Seed data (synthetic, matches the design mock-ups): domains FIN (412 assets), PROC (286), CUST (341), PPL (97) are
*facet counts* in the design; the seed has ~40 datasets spread across them, including exactly these mock-up rows:
`gold.fact_vendor_spend` (Spend by invoice line, Finance Data, 98, Certified, 2 h), `gold.dim_vendor` (94, Certified, 6 h),
`silver.sap_invoice_line` (91, In review, 2 h), `silver.oracle_po_line` (82, In review, 1 day), `bronze.vendor_files`
(67, Not certified, 4 h), `report.spend_monthly` (96, Certified, 1 day), `gold.fact_contract_sla` (89, In review, 1 day),
`gold.dim_cost_centre`; 120 days of `quality_score` history; issues DQ-1019…DQ-1042 as in screen 4; approvals as in
screen 5; lineage for `gold.fact_vendor_spend` as in screen 3 (SAP BKPF, BSEG / Oracle invoices / Vendor master →
silver.invoice_line, silver.vendor → gold.fact_vendor_spend → Spend report, Supplier scorecard).

## 6. REST API (`/api/v1`, JSON, OpenAPI). Errors: RFC 9457 `application/problem+json`.

Paging: `?page=0&size=25` → `{"items":[…],"total":n,"page":0,"size":25}`.

### Identity
- `GET /me` → `{"id","name","roles":[],"domains":[]}`
- `GET /people?q=` → `[{"id","name","team"}]` (people picker for issue assignment; matches name, team or email; max 50)

### Catalogue (FR-1, FR-2)
- `GET /search?q=&domain=&certification=&source=&page=&size=` →
  `{"total":24,"items":[DatasetSummary],"facets":{"domain":[{"value":"FIN","label":"Finance","count":412}],"certification":[{"value":"CERTIFIED","label":"Certified","count":318}],"source":[{"value":"Snowflake","count":620}]}}`
  `DatasetSummary = {"id","qualifiedName","name","description","domain","domainName","owner":"Finance Data","source","layer","qualityScore":98,"certification":"CERTIFIED","freshnessHours":2,"lastLoadAt"}`
  Search matches qualified name, name, description, column names, owner and glossary terms; results also include
  `"terms":[{"id","term","definition"}]` and `"owners":[{"id","name","team"}]` that match `q`. Facet counts in
  seed mode come from data (not the mock-up numbers).
- `GET /datasets/{id}` → DatasetSummary + `{"steward","classification","rowCount","sensitiveFields":["…"]|[],"certifiedAt","certificationExpiresAt","freshnessSlaHours","columns":[{"name","dataType","description","classification","personal":bool}],"terms":[…],"activeRules":n}`
  `{id}` accepts the UUID or the qualified name.
- `GET /glossary?q=` → `[{"id","term","definition","domain","steward","datasets":[{"id","qualifiedName"}]}]`
- `GET /domains` → `[{"code","name","datasetCount","score","target"}]`

### Quality (FR-3, FR-4)
- `GET /domains/{code}/scorecard?days=180` →
  `{"domain","domainName","overallScore":93,"target":95,"checksToday":4218,"passRateToday":97.1,"criticalFailures":3,"criticalPastSla":2,"certifiedPct":76,"certifiedChange90d":4,"trend":[{"date":"2026-05-01","score":92.4,"target":95}],"dimensions":[{"dimension":"COMPLETENESS","score":97,"weight":25}],"failingChecks":[FailingCheck]}`
  `FailingCheck = {"checkRunId","datasetId","dataset","ruleKey","check":"Total matches SAP ledger","result":"0.34% difference","severity":"CRITICAL","owner":"Finance Data","finishedAt"}`
- `GET /datasets/{id}/quality?days=90` → `{"score","score30d","trend":[…],"dimensions":[…],"failingChecks":[…],"rules":[Rule]}`
- `GET /rules?datasetId=` → `[Rule]`; `Rule = {"id","ruleKey","version","dataset","name","dimension","severity","expectationType","gitPath","gitCommit","active","blocksPublication","lastStatus","lastRunAt"}`
- `POST /rules/sync` (role Pipeline or Admin) body `{"gitCommit":"abc123","rules":[{"ruleKey","dataset":"gold.fact_vendor_spend","name","dimension","severity","expectationType","config":{…},"gitPath","reviewedBy","blocksPublication":bool}]}`
  → upserts; a changed `config`/severity/dimension creates a new version; rules missing from the payload are deactivated.
  Response `{"created":n,"versioned":n,"deactivated":n,"unchanged":n}`.
- `POST /check-runs` (role Pipeline) body `{"runId":"…","results":[{"ruleKey","ruleVersion","dataset","startedAt","finishedAt","status":"PASSED|FAILED|ERROR","observedValue","expectedValue","failedRowCount","totalRowCount","resultText","maskedSample":[{…}]}]}`
  → `{"accepted":n,"blockPublication":["gold.fact_vendor_spend"],"issuesCreated":["DQ-1043"]}`.
  Side effects, in one transaction per result: append `check_run` (+ sample), recompute today's `quality_score` for
  the dataset; for FAILED with severity CRITICAL: create (or reuse open) CRITICAL issue, suspend certification if
  certified (`certification_event` SUSPENDED), add Event Grid event `DataTrust.Quality.CheckFailed`, ServiceNow incident
  message and Teams message; MEDIUM: create or reuse MEDIUM issue (assigned to owner); LOW: issue in owner backlog
  (status OPEN). `blockPublication` lists datasets with a failed `blocks_publication` rule in this batch.
  Samples are masked again server-side for any column classified personal (value → `"***"`).
- `GET /check-runs?datasetId=&status=&from=&to=` → paged check runs.

Scoring (FR-4): `check_score` = 100 if PASSED; if FAILED with row counts, `max(0, 100 × (1 − failed/total))`;
otherwise 0. ERROR = 0. Dimension score (per dataset per day) = mean `check_score` of the **latest run of each active
rule** that day. Overall = Σ(weight × dimension score) / Σ(weights of dimensions that have checks), weights
COMPLETENESS 25, ACCURACY 30, TIMELINESS 20, UNIQUENESS 15, VALIDITY 10 (configurable `dt.quality.weights.*`).
`score30d` = mean of the last 30 daily overall scores. Domain score = mean of its datasets' latest overall scores.
All scores rounded to 1 decimal in the API, shown as integers in the UI.

### Lineage (FR-5)
- `GET /datasets/{id}/lineage?depth=2` → `{"focus":"<nodeId>","nodes":[{"id","name","type":"source|job|dataset|report","subtitle":"Databricks job","datasetId":null|"…","certification","qualityScore"}],"edges":[{"from","to"}]}`
- `GET /datasets/{id}/impact` → `[{"asset":"Spend report","type":"Power BI","owner":"Finance Analytics","users30d":184}]`
- `GET /datasets/{id}/changes` → `[{"at","summary":"Added tax_amount"}]`

### Issues (FR-6)
- `GET /issues?status=open|all|<STATUS>&mine=true&pastSla=true&domain=&severity=&page=&size=` → paged
  `Issue = {"id":"DQ-1042","title","dataset","datasetId","severity","owner","assignee","slaDueAt","slaState":"PAST|DUE|OK","slaText":"Past by 3 h"|"2 h left"|"2 days left","status","origin","createdAt","servicenowRef"}`
  Default sort: severity (CRITICAL first), then `slaDueAt`.
- `GET /issues/summary` → `{"open":27,"mine":5,"pastSla":4}`
- `POST /issues` `{"title","description","datasetId","severity"}` → Issue (owner = dataset owner; SLA from severity)
- `GET /issues/{id}` → Issue + `{"description","rootCause","history":[{"at","actor","fromStatus","toStatus","note"}]}`
- `PATCH /issues/{id}` `{"status"?,"assigneeId"?,"rootCause"?,"note"?}` → Issue. Resolving a CRITICAL issue without
  `rootCause` → 422. Resolving the last open critical issue of a dataset whose certification is SUSPENDED (and whose
  30-day score ≥ 90) restores it (`certification_event` RESTORED).

SLA (business time): CRITICAL 4 business hours, MEDIUM 3 business days, LOW 10 business days.
`slaText`: past → "Past by N h|d"; open → "N h left" (< 1 business day) or "N days left".

### Workflow (FR-7)
- `GET /approvals?status=PENDING|all&mine=true` → `[Approval]` (`mine` = waiting for a decision from the caller: caller owns
  the dataset's domain, or is steward/admin) `Approval = {"id","type","summary","dataset","datasetId","requestedBy","requestedById","requestedAt","age":"2 days","risk","status"}`
- `GET /approvals/{id}` → Approval + `{"detail":{…},"impact":{"downstreamAssets":6,"ownersNotified":"4 of 6","tests":"Passed","plannedRelease":"2026-11-18","rollback":"Restore Delta version"},"checks":[{"name":"Named owner","ok":true}],"history":[…]}`
  For CERTIFICATION, `checks` lists the certification rules: named owner, description, classification, lineage,
  active critical checks, 30-day score ≥ 90, no open critical issues.
- `POST /approvals` `{"type","datasetId","summary","detail":{…},"justification"}` → Approval (risk computed: ACCESS to
  RESTRICTED/CONFIDENTIAL = MEDIUM/HIGH, SCHEMA_CHANGE with downstream ≥ 5 = HIGH, CERTIFICATION = MEDIUM)
- `POST /approvals/{id}/decision` `{"decision":"APPROVE|REJECT|REQUEST_INFO","reason"}` → Approval.
  Requester cannot decide their own request (403, message "The requester cannot approve their own change.").
  Only the dataset's domain owner, a steward (certification) or admin may decide. Approving CERTIFICATION fails with 422
  listing unmet checks; when met: status CERTIFIED, `certified_at` now, expires +12 months. Every decision is audited.
  State machine: PENDING → APPROVED | REJECTED | INFO_REQUESTED; INFO_REQUESTED → PENDING (requester resubmits via
  `POST /approvals/{id}/resubmit`). Invalid transitions → 409.

### Integration and admin (FR-8)
- `GET /admin/integration-messages?channel=` (Admin, Steward) → paged messages
- `GET /admin/events` → paged outbox events
- `GET /admin/audit` → paged audit log
- `POST /admin/certification/expire` → runs the expiry job now (also scheduled daily)
- `POST /admin/search/reindex`, `POST /admin/catalog/sync` → 202

Scheduled jobs (Spring `@Scheduled`, ShedLock not needed for one replica): certification expiry (daily), sample purge
(daily), freshness check (hourly: dataset `last_load_at` older than `freshness_sla_hours` → TIMELINESS alert to the
engineer via Teams message), catalogue sync from Purview (daily, `purview` mode only), search index push (`azure` mode).

## 7. Quality engine ↔ rules

`quality-rules/<domain>/<dataset>.yml`:
```yaml
dataset: gold.fact_vendor_spend
source: { type: sql, database: estate, table: fin.fact_vendor_spend }   # or { type: file, path: finance/vendor_spend.parquet }
owner_review: f.owner
rules:
  - key: fin.vendor_spend.invoice_id_not_null
    name: Invoice ID is filled
    dimension: COMPLETENESS
    severity: CRITICAL
    blocks_publication: true
    expectation: expect_column_values_to_not_be_null
    kwargs: { column: invoice_id }
  - key: fin.vendor_spend.total_matches_ledger
    name: Total matches SAP ledger
    dimension: ACCURACY
    severity: CRITICAL
    expectation: reconcile_sum           # DataTrust custom check (SQL), see quality-engine README
    kwargs: { column: amount, reference_table: fin.sap_ledger_totals, reference_column: amount, tolerance_pct: 0.1 }
```
Engine loop: validate YAML against `quality-rules/schema.json` → `POST /rules/sync` → run each rule (GX expectation or
DataTrust custom SQL check: `reconcile_sum`, `freshness_within_hours`, `row_count_matches_source`) → mask failing samples
(hash or `***` for columns listed in `mask_columns` or classified personal) → `POST /check-runs` → write each result as a
JSON line to `${LAKE_ROOT}/bronze/check_results/run_date=YYYY-MM-DD/<runId>.jsonl` → if `blockPublication` contains a
dataset, write `${LAKE_ROOT}/control/blocked/<dataset>.json` (the publish step reads it and refuses to publish to Gold).
Engine auth: local → `POST /auth/dev-token {"persona":"pipeline"}`; Azure → managed identity token for `ENTRA_API_AUDIENCE`.

## 8. Lakehouse

Bronze (append-only, 2-year retention): `bronze.check_results` (from engine JSONL), `bronze.portal_snapshot`
(issues, certification events, dataset profiles pulled read-only from Azure SQL).
Silver: `silver.check_result` (standardised, linked to `dataset_id`, samples masked/dropped).
Gold: `fact_check_run`, `fact_dataset_score` (one row per dataset per day), `fact_data_issue` (incl. resolution hours),
`fact_certification`, `dim_date`, `dim_dataset` (SCD2), `dim_rule`, `dim_owner`, `dim_domain`.
Data quality on the platform itself: coverage (every certified dataset has an active critical rule), freshness (checks ran
in window), consistency (Gold daily scores reconcile with `dt.quality_score` within 0.5 points) → results written to
`gold.platform_checks`.

## 9. Cross-module build and deploy conventions

| Item | Convention |
|---|---|
| Images | `backend/Dockerfile`, `web/Dockerfile`, `quality-engine/Dockerfile`, `lakehouse/Dockerfile`; build context = that folder, except `quality-engine` (context = repo root, it copies `quality-rules/`) |
| Image names (ACR) | `datatrust-backend`, `datatrust-web`, `datatrust-quality-engine`, `datatrust-lakehouse`, tag = git SHA |
| Backend DB auth | `DT_DB_AUTH=sql` (user/password, local) or `msi` (Azure: JDBC `authentication=ActiveDirectoryManagedIdentity`, `msiClientId=${AZURE_CLIENT_ID}`) |
| Backend Azure settings | `AUTH_MODE=entra`, `CATALOG_SOURCE=purview`, `SEARCH_MODE=azure`, `EVENTS_MODE=eventgrid`, `INTEGRATION_MODE=live`; ServiceNow/Teams secrets as Key Vault references in env `SERVICENOW_USER`, `SERVICENOW_PASSWORD`, `TEAMS_WEBHOOK_URL`; `APPLICATIONINSIGHTS_CONNECTION_STRING` for OpenTelemetry |
| Backend port / health | 8080, `/actuator/health/liveness`, `/actuator/health/readiness` |
| Web runtime config | nginx container writes `/usr/share/nginx/html/assets/config.json` at start from env `AUTH_MODE`, `ENTRA_CLIENT_ID`, `ENTRA_TENANT_ID`, `API_SCOPE` (e.g. `api://datatrust-dev/access_as_user`), `API_BASE` (default `/api`); nginx proxies `/api/` to `BACKEND_URL` (default `http://backend:8080`) |
| Databricks | Asset Bundle in `databricks/databricks.yml`, targets `dev`, `test`, `prod`; jobs `datatrust-quality-<env>` (quality engine wheel, Spark mode, after each pipeline load / hourly) and `datatrust-lakehouse-<env>` (Bronze→Silver→Gold, daily + after quality job). Variables: `catalog` (`dt_<env>`), `api_url`, `api_audience`, `lake_root` (`abfss://lake@<storage>.dfs.core.windows.net`), `key_vault_scope`. Deploy: `cd databricks && databricks bundle deploy -t <env>` |
| Python packages | `quality-engine/pyproject.toml` (package `datatrust_quality`, console script `dt-quality`), `lakehouse/pyproject.toml` (package `datatrust_lakehouse`, console script `dt-lakehouse`); tests with `pytest` from each folder |
| Backend build | `cd backend && ./mvnw -B verify` (Java 25). Integration tests use Testcontainers (SQL Server) and are skipped when Docker is absent |
| Web build | `cd web && npm ci && npm run build && npm run test:ci` |
| DB bootstrap (local) | `backend/db-init/init.sql` creates database `DataTrust`, logins/users `dt_app` (db_owner) and `dt_lake` (read-only on `dt`); `estate/sql/*.sql` creates `DataTrustEstate` with `dt_scanner` (read-only) and synthetic source tables |
| Azure region | `australiaeast` (prod DR plan: `australiasoutheast`); environments `dev`, `test`, `prod` |
