# DataTrust backend

The Spring Boot API for the DataTrust data catalogue and quality portal. It implements `../docs/CONTRACT.md`, which is authoritative. The base path is `/api/v1`.

* Java 25 (Temurin), Spring Boot 4.2.1, Maven 3.9 (wrapper included)
* SQL Server via JDBC (`JdbcClient`) and Flyway (`flyway-sqlserver`)
* OAuth2 resource server (dev HS256 tokens, or Microsoft Entra ID)

## Run locally

```bash
# 1. SQL Server (or use the root docker-compose, which runs db-init/init.sql)
docker run -e ACCEPT_EULA=Y -e MSSQL_SA_PASSWORD='Local#Sa2026' -p 1433:1433 -d mcr.microsoft.com/mssql/server:2022-latest
sqlcmd -S localhost -U sa -P 'Local#Sa2026' -C -i db-init/init.sql \
       -v DT_DB_PASSWORD='DtLocal#App2026' DT_LAKE_DB_PASSWORD='DtLocal#Lake2026'

# 2. API (AUTH_MODE=dev by default, which also enables the seed data)
./mvnw spring-boot:run
```

* Swagger UI: http://localhost:8080/swagger-ui.html. OpenAPI JSON: `/v3/api-docs`.
* Health: `/actuator/health/liveness` and `/actuator/health/readiness`.
* Dev login: call `GET /api/v1/auth/dev-personas`, then `POST /api/v1/auth/dev-token {"persona":"owner"}`, and send the result as `Authorization: Bearer <token>`.

Tests:
* `./mvnw -B verify` runs the unit tests, the web-slice tests and the context smoke test.
* `DataTrustApiIT` runs against SQL Server 2022 with Testcontainers. It is skipped automatically when Docker is not available.

Docker: `docker build -t datatrust-backend .`
* The build is multi-stage: temurin 25 JDK to build, temurin 25 JRE to run.
* The container runs as non-root uid 10001 and listens on port 8080.
* `curl` is installed in the runtime image for the readiness healthcheck.

## Configuration (environment)

| Variable | Default | Meaning |
|---|---|---|
| `DT_DB_URL` | – | Full JDBC URL. Overrides host, port and name. |
| `DT_DB_HOST` / `DT_DB_PORT` / `DT_DB_NAME` | localhost / 1433 / DataTrust | |
| `DT_DB_USER` / `DT_DB_PASSWORD` | dt_app / local dev password | Used when `DT_DB_AUTH=sql`. |
| `DT_DB_AUTH` | `sql` | `msi` = Entra managed identity (`ActiveDirectoryManagedIdentity`). Set `AZURE_CLIENT_ID` for a user-assigned identity. |
| `AUTH_MODE` | `dev` | `dev` = HS256 tokens from `/auth/dev-token`. `entra` = Entra ID JWTs. |
| `JWT_DEV_SECRET` | dev constant | HS256 key for dev mode (at least 32 bytes). |
| `ENTRA_TENANT_ID` / `ENTRA_API_AUDIENCE` | – | Issuer/JWKS and audience for `entra` mode. Roles are read from the `roles` claim. |
| `DT_CORS_ORIGINS` | `http://localhost:4200` | Comma-separated list. |
| `DT_SEED_ENABLED` | follows `AUTH_MODE=dev` | Adds `db/seed` to the Flyway locations. |
| `DT_SEED_ADJUST` | `true` | Shifts the seed timestamps so they stay relative to "now" (see below). |
| `CATALOG_SOURCE` | `seed` | `purview` = sync assets and lineage from Microsoft Purview (`PURVIEW_ENDPOINT`). |
| `SEARCH_MODE` | `sql` | `azure` = Azure AI Search (`SEARCH_ENDPOINT`, `SEARCH_INDEX`). |
| `EVENTS_MODE` | `log` | `eventgrid` = the outbox relay publishes CloudEvents to `EVENTGRID_ENDPOINT`. |
| `INTEGRATION_MODE` | `log` | `live` = ServiceNow (`SERVICENOW_*`) and Teams (`TEAMS_WEBHOOK_URL`). |
| `DT_PORTAL_URL` | `http://localhost:4200` | Used for links in notifications. |
| `BUSINESS_TZ` | `Australia/Sydney` | Time zone of the SLA business calendar. |
| `DT_WEIGHT_*` | 25/30/20/15/10 | Quality dimension weights. |

Azure adapters authenticate with `DefaultAzureCredential` (managed identity in Azure).

## Module map

This is a modular monolith. Modules call each other only through services and domain events, never through another module's repositories.

```
com.datatrust
├─ common       errors (RFC 9457 + "errors" array), paging, Db/time helpers, BusinessCalendar,
│               audit, person directory (/people), datasource (sql|msi), seed config
├─ security     JWT decoding (dev|entra), CurrentUser, roles, domain Visibility, dev personas/token, /me
├─ integration  ports: EventPublisher (log|eventgrid via outbox), IntegrationGateway (log|live);
│               integration_message log, /admin endpoints
├─ catalogue    datasets, search (SearchService: sql|azure), glossary, domains,
│               CatalogSource (seed|purview), freshness + sync jobs
├─ quality      rules (versioned sync), check-run ingestion (append-only), masking, scoring, scorecards
├─ issues       data issues, SLA policy (business time), ServiceNow incident on CRITICAL
├─ lineage      upstream/downstream graph, impact (downstream usage + changes)
└─ workflow     approvals (explicit state machine), risk policy, certification lifecycle,
                devseed adjuster
```

Event flow:
* `quality` publishes `CriticalCheckFailedEvent`; `workflow` suspends the certification.
* `issues` publishes `IssueResolvedEvent`; `workflow` may restore the certification.
* Externally visible events go through `dt.outbox_event` (`EventPublisher`).

## Endpoints (`/api/v1`)

* **Auth**
  * `GET /auth/dev-personas`, `POST /auth/dev-token` (dev only)
  * `GET /me`, `GET /people?q=`
* **Catalogue**
  * `GET /search`, `GET /datasets/{id}`
  * `GET /glossary`, `GET /domains`, `GET /domains/{code}/scorecard`
* **Quality**
  * `GET /datasets/{id}/quality`
  * `GET /rules`, `POST /rules/sync` (Pipeline/Admin)
  * `GET /check-runs`, `POST /check-runs` (Pipeline)
* **Lineage**
  * `GET /datasets/{id}/lineage`, `GET /datasets/{id}/impact`
* **Issues**
  * `GET /issues`, `GET /issues/summary`
  * `POST /issues`, `GET /issues/{id}`, `PATCH /issues/{id}`
* **Approvals**
  * `GET /approvals`, `POST /approvals`, `GET /approvals/{id}`
  * `POST /approvals/{id}/decision`, `POST /approvals/{id}/resubmit`
* **Admin**
  * `GET /admin/integration-messages`, `GET /admin/events`, `GET /admin/audit`
  * `POST /admin/certification/expire`, `POST /admin/search/reindex`, `POST /admin/catalog/sync`

## Design notes

* **Approval state machine.** This is an explicit `EnumMap` transition table in `workflow/ApprovalStateMachine`: (state, action) → state. Spring Statemachine was deliberately not used. The lifecycle is small and fixed, and a plain table is easier to read, test exhaustively (see `ApprovalStateMachineTest`) and persist as one status column. Spring Statemachine would also add persistence and configuration overhead.
* **Separation of duties.** The requester can never approve their own request. The service rejects it with 403, and the database enforces it with `ck_approval_requester_not_approver`.
* **Append-only evidence.**
  * `dt.check_run` and `audit.audit_log` have `INSTEAD OF UPDATE, DELETE` triggers.
  * Masked samples live in `dt.check_run_sample` and are purged after their retention period.
* **Scoring.**
  * The check score is the pass-rate percentage.
  * The dimension score is the mean of the latest run per active rule.
  * The overall score is the weighted mean across dimensions.
  * The 30-day score is the mean of the daily scores.
  * `ERROR` results never block publication.
* **SLA.** The SLA is measured in business time (Mon–Fri 09:00–17:00 in `BUSINESS_TZ`): CRITICAL 4 h, MEDIUM 3 business days, LOW 10 business days.
* **Seed data** (`db/seed`, versions V100+) is synthetic only. It holds 40 datasets, 120 days of scores, issues DQ-1019..DQ-1042, approvals AR-1001..AR-1006, and the lineage needed to reproduce the five design screens.
  * `DevSeedAdjuster` runs at startup and every day. It shifts every seeded timestamp by (now − anchor), so the screens stay "relative to now".
  * Open seed issues are placed on the business calendar so that their SLA texts (for example DQ-1042 "Past by 3 h") hold.
