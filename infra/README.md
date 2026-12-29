# DataTrust on Azure: infrastructure and pipelines

Terraform for the DataTrust Azure environments (**dev**, **test**, **prod** in Australia East; recovery plan for
Australia Southeast) and the GitHub Actions workflows that build, deploy and operate them. Nothing here has been
deployed yet. Module contract: [docs/CONTRACT.md](../docs/CONTRACT.md).

## What gets built

| Design (Solution Design Document) | Azure resource | Terraform |
|---|---|---|
| Hub VNet: Azure Firewall, VPN Gateway, Bastion, Private DNS | Hub VNet, central private DNS zones linked to every VNet; Firewall (`enable_firewall`), VPN gateway + optional site-to-site connection (`enable_vpn_gateway`, `onprem_vpn`), Bastion (`enable_bastion`) | [network.tf](terraform/platform/network.tf), [firewall.tf](terraform/platform/firewall.tf) |
| Application spoke | Internal Container Apps environment (workload profiles), API Management subnet, private endpoints: Azure SQL, AI Search, Key Vault, ACR, Event Grid | [network.tf](terraform/platform/network.tf), [apps.tf](terraform/platform/apps.tf) |
| Data spoke | VNet-injected Databricks (no public IP, NAT gateway), integration subnet (self-hosted IR for on-premises sources), private endpoints: ADLS (dfs, blob, queue), Purview (account, portal), Snowflake (Private Link, `snowflake_private_link`) | [network.tf](terraform/platform/network.tf), [data.tf](terraform/platform/data.tf), [shared.tf](terraform/platform/shared.tf) |
| Front Door + WAF | Front Door Premium, WAF (Default Rule Set 2.1, Bot Manager 1.1, per-IP rate limit), Private Link origin to the Container Apps environment | [edge.tf](terraform/platform/edge.tf) |
| API Management (auth, throttling) | APIM internal VNet mode (Developer in dev/test, Premium in prod), API `datatrust` on `/api` with `validate-jwt` (Entra ID) and rate limit per caller, App Insights logger | [edge.tf](terraform/platform/edge.tf) |
| Container Apps: Java 25, Spring Boot | `datatrust-backend` (internal ingress :8080, health probes, env per contract section 9, Key Vault references) and `datatrust-web` (nginx, `BACKEND_URL` = APIM gateway) | [apps.tf](terraform/platform/apps.tf) |
| Azure SQL (workflow, scores) | Entra-only server, database `DataTrust` (serverless in dev/test), auditing to Log Analytics, geo-redundant backups in prod | [data.tf](terraform/platform/data.tf) |
| Azure AI Search (catalogue index) | Search service, local auth off, private; the backend creates the index `datatrust-catalogue` | [data.tf](terraform/platform/data.tf) |
| Event Grid (quality events) | Topic (CloudEvents 1.0, Entra auth only, private) + placeholder subscription to the `quality-events` storage queue | [data.tf](terraform/platform/data.tf) |
| Microsoft Purview | Account with managed resource group, private endpoints (`enable_purview`, or `existing_purview_endpoint`) | [data.tf](terraform/platform/data.tf) |
| ADLS Gen2, Delta | Lake account (HNS, no shared keys), containers `lake`, `landing`, `catalog`; Bronze check results kept 2 years | [data.tf](terraform/platform/data.tf) |
| Data Factory | Managed VNet, managed private endpoint to the lake, placeholder pipeline `pl_ingest_landing` + trigger | [data.tf](terraform/platform/data.tf) |
| Databricks (quality engine, lakehouse) | Premium workspace; access connectors; Unity Catalog `dt_<env>` (bronze, silver, gold, control), storage credential + external locations, service credentials for the job identities, Key Vault-backed secret scope `datatrust-kv`, job cluster policy | [data.tf](terraform/platform/data.tf), [databricks/main.tf](terraform/databricks/main.tf) |
| Entra ID, managed identities | App registrations: API (scope `access_as_user`, app roles from contract section 4) and portal (SPA); identities `backend`, `web`, `quality`, `lakehouse` | [entra.tf](terraform/platform/entra.tf), [shared.tf](terraform/platform/shared.tf) |
| Key Vault, no secrets in code | RBAC vault, private endpoint + firewall, placeholders `servicenow-user`, `servicenow-password`, `teams-webhook-url`, `snowflake-scanner-private-key` (values set once by an operator) | [shared.tf](terraform/platform/shared.tf) |
| Monitoring, Defender | Log Analytics, Application Insights, diagnostic settings (allLogs) for every service; Defender for Cloud plans (`enable_defender`) | [shared.tf](terraform/platform/shared.tf), [security.tf](terraform/platform/security.tf) |

Request path: browser → Front Door + WAF → (Private Link) → `datatrust-web` (nginx) → `/api/` → APIM (validate-jwt,
rate limit) → `datatrust-backend` → Azure SQL / AI Search / Purview / Event Grid / Key Vault.
Quality path: Databricks job `datatrust-quality-<env>` (identity `quality`, Pipeline role) → APIM → backend; results
to `lake/bronze/check_results`; `datatrust-lakehouse-<env>` builds Silver/Gold and reads Azure SQL read-only.

### Access granted

| Identity | Access |
|---|---|
| backend | Key Vault Secrets User; Search Index Data Contributor + Search Service Contributor; EventGrid Data Sender; AcrPull; Azure SQL `db_owner` (Flyway) via [sql-grant-identities.sh](scripts/sql-grant-identities.sh); Purview root collection Data Reader via [purview-roles.sh](scripts/purview-roles.sh) |
| web | AcrPull |
| quality, lakehouse | Storage Blob Data Contributor on the lake; Pipeline app role on the API; Unity Catalog service credentials `dt-<env>-quality` / `dt-<env>-lakehouse`; lakehouse: Azure SQL `db_datareader` |
| catalog access connector | Storage Blob Data Contributor on the lake (Unity Catalog storage credential) |
| Data Factory | Storage Blob Data Contributor on the lake; Purview Data Curator (lineage) |
| Purview | Storage Blob Data Reader on the lake (scans) |
| AzureDatabricks app | Key Vault Secrets User (Key Vault-backed secret scope) |

## Terraform stacks

| Stack | Run by | State |
|---|---|---|
| [terraform/bootstrap](terraform/bootstrap/) | An admin, **once**, from a workstation | local |
| [terraform/platform](terraform/platform/) | Infra workflow | `datatrust/<env>/platform.tfstate` |
| [terraform/databricks](terraform/databricks/) | Infra workflow, after platform | `datatrust/<env>/databricks.tfstate` |

Environment settings: `terraform/platform/environments/<env>.tfvars` (+ `<env>.backend.hcl` in both stacks).
Providers: azurerm 4.x (`~> 4.81`, per the contract), azuread 3.x, databricks 1.x. Each environment has its own
address space (dev 10.60–62, test 10.64–66, prod 10.68–70), so they can later share a hub or connect to on-premises.

### Main toggles

| Variable | dev | test | prod | Notes |
|---|---|---|---|---|
| `enable_firewall` | false | false | true | Routes spoke-to-spoke and Container Apps outbound through the firewall; without it, spokes peer directly |
| `enable_vpn_gateway` / `onprem_vpn` | false | false | true / set it | Shared key from the `VPN_SHARED_KEY` secret |
| `enable_bastion` | false | false | true | |
| `enable_apim` / `apim_sku` | true / Developer_1 | true / Developer_1 | true / Premium_1 | Developer has no SLA |
| `enable_front_door` | true | true | true | |
| `enable_purview` | true | true | true | Design open question; set false (or `existing_purview_endpoint`) if licensing is not ready: the backend then runs `CATALOG_SOURCE=seed` |
| `sql_sku` | GP_S_Gen5_2 | GP_S_Gen5_2 | GP_Gen5_2 | Serverless auto-pauses after 60 min |
| `search_sku` | basic | basic | standard | |
| `integration_mode` | log | live | live | ServiceNow / Teams |
| `enable_defender` | false | false | true | Subscription-wide: enable in one environment per subscription |
| `acr_public_network_access` | true | true | true | GitHub-hosted runners push images; set false with self-hosted runners |
| `monthly_budget` | 2500 | 3000 | 12000 | Per resource group, alerts at 80% forecast and 100% |

## Workflows

| Workflow | Trigger | What it does |
|---|---|---|
| [ci.yml](../.github/workflows/ci.yml) | Pull requests; push to `main`/`development`; manual | Backend `./mvnw verify` (Java 25, Testcontainers), web build + `test:ci`, quality engine and lakehouse pytest + wheels, `dt-quality validate` / `test-rules` on `quality-rules/`, Terraform fmt/validate (3 stacks), shellcheck, Trivy config (report-only) and repository secret/vuln scan, build + Trivy scan of the 4 images. No Azure access |
| [infra.yml](../.github/workflows/infra.yml) | PR touching `infra/` (plan dev); manual `plan` or `apply` with environment | Platform plan/apply → approve Front Door / Data Factory private endpoints → SQL users for the identities → Purview roles → Databricks stack |
| [deploy-apps.yml](../.github/workflows/deploy-apps.yml) | Push to `main` touching app code (dev); manual with environment (+ branch via "Use workflow from") | Build, scan, push `datatrust-backend`, `-web`, `-quality-engine`, `-lakehouse` (tag = git SHA) → roll out backend then web → `databricks bundle deploy -t <env>` → smoke test (`/` = 200, `/api/v1/me` = 401) |
| [env-power.yml](../.github/workflows/env-power.yml) | Daily 17:00 Sydney time (stop); manual start/stop/status with environment | See [Cost](#cost) |
| [destroy-dev.yml](../.github/workflows/destroy-dev.yml) | Manual, dev only, type `destroy-dev` | Destroys the Databricks configuration and the dev platform (keeps state and the deployer identity) |

Every Azure job is skipped while the `AZURE_CLIENT_ID` variable is missing, so CI is green before Azure is set up.
Approval gates are GitHub environments: apply, deploy and destroy jobs run in `<env>`; read-only/build jobs and the
start/stop workflow run in `<env>-ops`.

## First-time setup

1. **Push this repository to GitHub.**
2. **Run the bootstrap stack** as a subscription Owner who can also grant Microsoft Graph permissions:
   ```bash
   cd infra/terraform/bootstrap
   az login
   terraform init
   terraform apply -var="subscription_id=<subscription-id>" -var="github_repository=<owner>/<repo>"
   terraform output github_variables
   ```
   This creates the state storage, the deployer identity trusted by GitHub OIDC (federated credentials for `dev`,
   `test`, `prod`, `dev-ops`, `test-ops`, `prod-ops`, pull requests and `main`), its roles (Contributor plus role
   assignment rights limited to the roles the platform assigns) and Graph `Application.ReadWrite.OwnedBy`.
3. **GitHub → Settings → Secrets and variables → Actions → Variables**: add the six values from `github_variables`:
   `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `TFSTATE_RESOURCE_GROUP`, `TFSTATE_STORAGE_ACCOUNT`,
   `TFSTATE_CONTAINER`. Optional variables: `COST_TIMEZONE` (default `Australia/Sydney`), `COST_STOP_HOUR` (`17`),
   `COST_STOP_ENVIRONMENTS` (`dev`), `FIREWALL_DEALLOCATE` (`0`).
   Secrets: only `VPN_SHARED_KEY`, and only if `onprem_vpn` is set (repository secret, so plans can read it too).
   There are no Azure credentials to store.
4. **GitHub → Settings → Environments**: create `dev`, `test`, `prod` (required reviewers on `test` and `prod`;
   restrict `prod` to the `main` branch) and `dev-ops`, `test-ops`, `prod-ops` with **no** reviewers (nightly stop,
   on-demand start, image builds). For prod, also restrict `prod-ops` to `main`.
5. **Edit `terraform/platform/environments/<env>.tfvars`**: `budget_contact_emails`, `apim_publisher_email`,
   `servicenow_url`, and for prod `onprem_vpn`.
6. **Run Infra** (Actions → Infra → Run workflow → `apply`, environment `dev`). The first run takes 60–90 minutes,
   mostly API Management.
7. **Set the integration secrets once** in the environment's Key Vault (the workflow summary names it), from a
   machine allowed through its firewall: `az keyvault secret set --vault-name <kv> --name servicenow-password --value ...`
   (also `servicenow-user`, `teams-webhook-url`, `snowflake-scanner-private-key`). Terraform never overwrites them.
8. **Assign people to app roles**: Entra ID → Enterprise applications → `DataTrust API (<env>)` → Users and groups
   (roles `DataConsumer`, `DataOwner`, `DataSteward`, `DataEngineer`, `DataOfficeLead`, `Admin`; prefer groups).
9. **Run Deploy apps** for the environment. It deploys the apps and the Databricks bundle and smoke-tests the portal.
10. **Databricks job identities**: register the `quality` / `lakehouse` identities (or the service principal the
    bundle runs as) in the Databricks account and pass them as `job_principals` to the Databricks stack to grant
    catalog, external-location and service-credential access.

Manual `plan` runs use the `main` federated credential, so run them from `main` (pull requests plan dev
automatically). `apply` can run from any branch allowed by the environment's deployment-branch rules.

## Design choices for dev (and what changes for prod)

| Topic | Dev | Prod |
|---|---|---|
| Spoke routing | Spokes peered directly, no firewall | Through Azure Firewall (network + FQDN rules); Databricks keeps the NAT gateway for its control plane |
| On-premises sources | None | VPN gateway in the hub (gateway transit to both spokes); self-hosted IR in `snet-integration` |
| Deployment runners | GitHub-hosted; Key Vault / SQL / Purview public endpoints opened for the runner during a run; registry public for pushes | Self-hosted runners in the VNet; all PaaS endpoints private only |
| Databricks | Workspace UI public, clusters without public IPs | Front-end Private Link, `NoAzureDatabricksRules` |
| Availability | Single zone, LRS | Zone-redundant Container Apps, SQL, Search replicas, ZRS lake, ACR geo-replica in Australia Southeast, geo-redundant SQL backups |
| Data | Synthetic (dev), masked (test) | Live |

## Cost

Rough dev monthly cost drivers (list prices, AUD, always-on unless stopped):

| Item | ~AUD / month | Stoppable |
|---|---|---|
| API Management Developer | 75 | no |
| Front Door Premium (base fee + WAF managed rules) | 520 | no |
| AI Search Basic | 115 | no |
| Purview (account + scans) | ~600+ depending on capacity units and scans | no |
| Private endpoints (~12) + NAT gateway + public IPs | 190 | no |
| Container Apps backend (1 vCPU / 2 GiB) + web | 90 | yes |
| Azure SQL serverless (GP_S_Gen5_2, auto-pause) | 40–350 by usage | auto-pauses |
| Databricks job clusters (hourly quality + daily lakehouse) | 200–600 by schedule | yes |
| Log Analytics, storage, Event Grid, ADF | 50–150 | no |
| *Optional:* Azure Firewall Standard / VPN gateway VpnGw1AZ / Bastion Standard | 1,400 / 300 / 330 | firewall: deallocate |

Budgets (`monthly_budget`) alert at 80% (forecast) and 100%. Run **Destroy dev** when it isn't needed for days.

### Nightly stop and on-demand start

[env-power.yml](../.github/workflows/env-power.yml) runs [scripts/env-power.sh](scripts/env-power.sh):

| Component | Stop | Start |
|---|---|---|
| Container apps `datatrust-backend`, `datatrust-web` | Stopped (not billed) | Started |
| Databricks jobs `datatrust-quality-<env>`, `datatrust-lakehouse-<env>` | Schedules/triggers paused, runs cancelled | Unpaused |
| Data Factory triggers | All stopped | `tr_ingest_landing` started |
| Azure SQL serverless | Nothing to call: auto-pauses after 60 idle minutes | Resumes on first connection |
| Azure Firewall (if enabled and `FIREWALL_DEALLOCATE=1`) | Deallocated | Re-allocated |

API Management, Front Door, AI Search, Purview, VPN gateway, Bastion, the NAT gateway, private endpoints and storage
can't be stopped.

- **Nightly stop:** every day at 17:00 in `COST_TIMEZONE` (default `Australia/Sydney`). The workflow is scheduled at
  06:00 and 07:00 UTC and acts only on the run that falls at 17:00 local, so the time is right in both AEDT and AEST.
  If you change the time zone, change the two cron lines too. Scheduled runs use the default branch and GitHub can
  delay them by a few minutes.
- **On demand:** Actions → **Environment start/stop** → Run workflow → branch, `start`/`stop`/`status`, environment.
- **Deploying while stopped:** `databricks bundle deploy` re-applies the bundle's pause state; the container apps
  stay stopped and the smoke test fails. Run **start** first.
- **Firewall drift:** while deallocated, Terraform plans show the firewall IP configuration as a change. Start first.
- **Who can run it:** `<env>-ops` has no reviewers, so anyone who can push a branch it allows can use the deployer
  identity there. Restrict deployment branches on `prod-ops` (and `test-ops`), or give these workflows a separate
  identity with only start/stop rights.

## Scripts

| Script | Purpose |
|---|---|
| [env-power.sh](scripts/env-power.sh) | `stop|start|status <env>` (above) |
| [approve-private-endpoints.sh](scripts/approve-private-endpoints.sh) | Approves pending private endpoint connections (Front Door → Container Apps environment, Data Factory → lake) |
| [kv-firewall.sh](scripts/kv-firewall.sh) | Opens/closes the Key Vault firewall for the runner IP |
| [sql-grant-identities.sh](scripts/sql-grant-identities.sh) | Contained Entra users: backend identity `db_owner` (Flyway), lakehouse identity `db_datareader` (`sqlcmd -G`, `CREATE USER ... WITH SID`, no Graph permission needed) |
| [purview-roles.sh](scripts/purview-roles.sh) | Purview root collection: backend Data Reader, Data Factory Data Curator |

## Validation status

- `terraform fmt -recursive -check` and `terraform init -backend=false && terraform validate` pass for all three
  stacks (azurerm 4.81, azuread 3.10, databricks 1.149). The workflow YAML parses.
- Nothing has been planned or applied against Azure. These need a real deployment to confirm: Front Door Private
  Link to the internal Container Apps environment, Event Grid delivery to the firewalled storage queue, the
  Key Vault-backed secret scope creation with the deployer's token, Unity Catalog service credentials, the Pipeline
  app role assignment with `Application.ReadWrite.OwnedBy`, Purview private endpoints and APIM internal DNS.
