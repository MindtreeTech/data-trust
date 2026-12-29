# DataTrust: data catalogue and quality portal

DataTrust helps people find trusted data, see where it came from, and know whether it is fit for use. It combines
Purview catalogue metadata, quality checks run as code, scores, lineage, issue tracking and owner approvals in one portal.
Built from the DataTrust Solution Design Document (Draft 1.0); module contract in [docs/CONTRACT.md](docs/CONTRACT.md).

```
Users ─► Front Door + WAF ─► web (Angular, nginx) ─► API Management ─► backend (Java 25, Spring Boot)
                                                                         │  catalogue · quality · lineage
                                                                         │  issues · workflow · integration
          Azure SQL (workflow, scores) ◄──────────────────────────────────┤
          Azure AI Search · Purview · Event Grid · ServiceNow · Teams ◄───┘
Databricks: quality-engine (Great Expectations) ─► POST /api/v1/check-runs ; lakehouse Bronze → Silver → Gold ─► Power BI
```

## Repository

| Folder | What | Tech |
|---|---|---|
| [backend/](backend/) | Modular monolith API: catalogue, quality, lineage, issues, workflow, integration | Java 25, Spring Boot 4.2, Flyway, SQL Server |
| [web/](web/) | Portal: Catalogue, Quality scorecard, Lineage, Issues, Approvals, Admin | Angular 22, Material, AG Grid, ECharts, Cytoscape.js, MSAL |
| [quality-rules/](quality-rules/) | Rules as code (44 rules, 9 files), each with valid/invalid test data | YAML + JSON Schema |
| [quality-engine/](quality-engine/) | Runs the rules, masks failed samples, posts results, can block Gold publishing | Python 3.12, Great Expectations 1.25 |
| [lakehouse/](lakehouse/) | Bronze/Silver/Gold check history and reporting model, platform self-checks | PySpark 4 + Delta Lake |
| [databricks/](databricks/) | Asset Bundle: `datatrust-quality-<env>`, `datatrust-lakehouse-<env>` jobs | Databricks |
| [estate/](estate/) | Synthetic monitored data estate with seeded defects (dev only) | SQL Server, CSV/Parquet |
| [powerbi/](powerbi/) | Data office report model and DAX measures | Power BI |
| [infra/](infra/) | Terraform: bootstrap, platform (hub-and-spoke, apps, data, edge), databricks | Terraform, azurerm 4.x |
| [.github/workflows/](.github/workflows/) | `ci`, `infra`, `deploy-apps`, `env-power`, `destroy-dev` | GitHub Actions + OIDC |

## Run locally

Needs Docker Desktop.

```bash
cp .env.example .env          # optional: change local passwords
docker compose up --build
```

| URL | What |
|---|---|
| http://localhost:4200 | Portal: pick a persona (e.g. *S. Steward · Data Office*, *Finance Data* owner) |
| http://localhost:8080/swagger-ui.html | API documentation |
| localhost:1433 | SQL Server (`DataTrust`, `DataTrustEstate`) |

Local stand-ins replace Azure services: seeded catalogue for Purview, SQL search for AI Search, log tables for Event
Grid, ServiceNow and Teams (shown on the Admin screen), and containers for Databricks. The quality engine runs every
5 minutes against the synthetic estate; its failures (ledger difference, late invoices, duplicate vendor tax IDs,
invalid currency codes) appear on the scorecard and raise issues.

**Without Docker** (UI only): `cd web && npm install && npm run mock-api` in one terminal, `npm run start:mock` in
another, then open http://localhost:4200.

## Build and test

| Module | Command | Result at hand-over |
|---|---|---|
| backend | `cd backend && ./mvnw -B verify` (JDK 25) | 95 tests pass; 9 SQL Server integration tests run only where Docker exists (CI) |
| web | `cd web && npm ci && npm run build && npm run test:ci` | build OK, 55 tests pass; 11 Playwright e2e specs pass against the mock API |
| quality-engine | `cd quality-engine && pip install -e ".[dev]" && pytest` | 187 tests pass |
| quality-rules | `dt-quality --rules-dir quality-rules validate` then `test-rules` | 44 rules valid |
| lakehouse | `cd lakehouse && pip install -e ".[dev]" && pytest` (Java 17+) | 29 tests pass |
| infra | `terraform fmt -check -recursive`, `terraform validate` per stack | valid |

## Deploy to Azure

Nothing is deployed yet. Follow [infra/README.md](infra/README.md): run the bootstrap stack once, create the GitHub
environments (`dev`, `test`, `prod` and `dev-ops`, `test-ops`, `prod-ops`) and variables, then use the **Infra**
workflow (plan/apply) and **Deploy apps** workflow. **Env power** stops dev at 17:00 Australia/Sydney every day and
starts or stops any environment on demand. Rough dev cost is AUD 1,900–2,700 a month (Front Door, Purview and
Databricks are the largest items; firewall, VPN gateway and Bastion are off in dev).

## Known limits

- SQL migrations, seed data and the Docker images have not been run here (no Docker on the build machine); CI runs them.
- Azure adapters (Purview, AI Search, Event Grid, managed-identity SQL login, ServiceNow, Teams) are implemented but
  untested until a real deployment.
- In Azure (`AUTH_MODE=entra`) the synthetic seed is off; the catalogue fills from Purview. Set `DT_SEED_ENABLED=true`
  on the dev backend to demo with synthetic data.
- The SLA clock counts Mon–Fri 09:00–17:00 in `BUSINESS_TZ`; public holidays are not yet modelled.
- Approval workflow uses an explicit transition table rather than Spring Statemachine (see backend README).
