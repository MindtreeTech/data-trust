# DataTrust web portal

Angular portal for DataTrust (data catalogue and quality portal). It covers the five screens from the design
(section 7) plus Admin. API shapes, roles and runtime settings come from [`../docs/CONTRACT.md`](../docs/CONTRACT.md)
(sections 4, 6 and 9).

| | |
|---|---|
| Framework | Angular 22 (standalone components, signals, `httpResource`, lazy-loaded routes, zoneless) |
| UI | Angular Material 22, AG Grid Community 37 (data-heavy tables), ECharts 6 via ngx-echarts (charts), Cytoscape.js 3.35 (lineage) |
| Auth | Dev personas (backend `AUTH_MODE=dev`) or Microsoft Entra ID via MSAL Browser 5 (redirect sign-in) |
| Tests | Vitest 5 through `@angular/build:unit-test` (jsdom); Playwright + `@axe-core/playwright` for e2e |
| Runtime | nginx (alpine) container: serves the build, writes `assets/config.json` from env, proxies `/api/` |

## Screens and routes

| Route | Screen | Who sees it |
|---|---|---|
| `/catalogue?q=&domain=&certification=&source=&page=` | 1. Data catalogue: search, facets with counts, results grid (quality, status, freshness) | everyone |
| `/datasets/:id` | Dataset detail: profile, freshness, quality trend and dimensions, rules, schema; **Request access**, **Report issue**, **Request certification**, **View lineage** | everyone (API filters by domain and classification) |
| `/quality?domain=FIN` | 2. Quality scorecard per domain (default Finance): KPIs, score trend with target, score by dimension, failing checks | everyone |
| `/lineage/:id` (`/lineage` → `gold.fact_vendor_spend`) | 3. Lineage: Cytoscape graph (sources amber, focus highlighted, reports right), **Selected dataset** card, keyboard-friendly lineage table, impact of a change, recent changes | everyone |
| `/issues?view=open\|mine\|pastSla\|all&domain=&id=` | 4. Issue tracker: views with counts, domain menu, grid, side panel (status, assign to me, root cause, note, history), **New issue** dialog | everyone; editing for owners, stewards, engineers, admins |
| `/approvals?show=all&id=` | 5. Owner approvals: queue, detail panel (schema-change impact, access role, certification checklist), **Approve / Reject / Ask for details**, resubmit | queue and buttons for owners, stewards, admins; others see their own requests |
| `/admin` | Integration messages (ServiceNow, Teams), Event Grid events, audit log; job buttons for admins | Admin, DataSteward |

Navigation and buttons follow the user's roles (`/api/v1/me`); the API enforces the same permissions. The requester's
own approval requests show "The requester cannot approve their own change." and the buttons are disabled.

## Run locally

```bash
npm ci

# Option A: against the mock API (no backend needed)
npm run mock-api      # http://localhost:8090
npm run start:mock    # http://localhost:4200, proxies /api → http://localhost:8090 (proxy.mock.json)

# Option B: against the Spring Boot backend on :8080 (docker compose or ./mvnw spring-boot:run)
npm start             # http://localhost:4200, proxies /api → http://localhost:8080 (proxy.conf.json)
```

Sign in by choosing a persona (consumer, owner, owner2, steward, engineer, admin). The account menu in the top bar
switches persona in dev mode. Mock-up screenshots use the steward ("S. Steward · Data Office").

### Mock API

`mock-api/server.mjs` is plain Node (no dependencies). It serves every endpoint the UI uses with synthetic data
that matches the mock-ups (40 datasets including all mock-up rows, 120+ days of scores, issues DQ-1019…DQ-1042,
approvals AR-2001…AR-2004, lineage for `gold.fact_vendor_spend`). It applies persona roles and domains like the
backend (domain visibility, RESTRICTED datasets, admin-only endpoints, self-approval 403, certification 422 with
unmet checks, critical issue root cause 422), and returns RFC 9457 `application/problem+json` errors. State is kept in
memory; restart it to reset. Port: `PORT` env, default 8090.

## Runtime configuration

The app reads `assets/config.json` at start (before routing). The container writes it from env:

| Env | config.json | Default |
|---|---|---|
| `AUTH_MODE` | `authMode` (`dev` \| `entra`) | `dev` |
| `ENTRA_CLIENT_ID` | `entraClientId` (SPA app registration) | empty |
| `ENTRA_TENANT_ID` | `entraTenantId` | empty |
| `API_SCOPE` | `apiScope`, e.g. `api://datatrust-dev/access_as_user` | empty (falls back to `api://<clientId>/.default`) |
| `API_BASE` | `apiBase`; calls go to `${apiBase}/v1/...` | `/api` |
| `BACKEND_URL` | (nginx only) upstream for `/api/`: scheme + host[:port], no path | `http://backend:8080` |
| `NGINX_RESOLVER` | (nginx only) DNS resolver for the upstream | first `nameserver` in `/etc/resolv.conf`, else `127.0.0.11` |

- **dev**: personas from `GET /api/v1/auth/dev-personas`, token from `POST /api/v1/auth/dev-token`, kept in
  `sessionStorage` (`dt.devToken`) until `expiresAt`.
- **entra**: MSAL redirect sign-in; the HTTP interceptor adds a bearer token for `apiScope` to calls under `apiBase`
  only. MSAL is lazy-loaded, so dev mode never downloads it.
- A 401 from the API ends the session and returns to the sign-in page.

## Container

```bash
docker build -t datatrust-web .
docker run -p 4200:80 -e BACKEND_URL=http://host.docker.internal:8080 datatrust-web
# Azure: -e AUTH_MODE=entra -e ENTRA_CLIENT_ID=... -e ENTRA_TENANT_ID=... \
#        -e API_SCOPE=api://datatrust-dev/access_as_user -e BACKEND_URL=https://apim-dt-dev.azure-api.net
```

Multi-stage: `node:24-alpine` builds, `nginx:1.31-alpine` serves (with `apk upgrade` and the CA bundle).
`docker/15-datatrust.envsh` is sourced by the nginx entrypoint: it writes `config.json`, normalises `BACKEND_URL`
and derives `BACKEND_HOST` (Host header), `BACKEND_SNI` (TLS server name) and `NGINX_RESOLVER`; then
`docker/default.conf.template` is rendered (only those variables are substituted). The `/api/` proxy works for
plain HTTP (`http://backend:8080`) and for the HTTPS API Management gateway (SNI, TLS 1.2+, certificate
verification against the system CA bundle, Host set to the upstream host). The upstream name is resolved at request
time, so nginx starts even when the backend is not up yet.

`/` (Front Door and container probes) returns `index.html` with 200 and needs no auth; `/healthz` returns `ok`.
Security headers: CSP, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`, HSTS.
Hashed assets are cached for a year, `index.html` and `config.json` are not cached.

## Build and test

```bash
npm run build      # production build to dist/web/browser
npm run test:ci    # unit tests (Vitest, jsdom)
npm run e2e        # Playwright against http://localhost:4200 (start the mock API and start:mock first)
```

Unit tests cover formatting (freshness text, score and SLA colours), the config service, auth service, interceptor,
guards, API errors, pills, lineage layout, issue helpers, and the catalogue and approvals components. The e2e specs
(`e2e/`) walk the five screens, dataset detail, admin and role rules against the mock API, and run axe-core
WCAG 2.2 AA checks (charts, the lineage canvas and AG Grid internals are excluded from axe; the lineage table and
chart data tables are the accessible equivalents).

## Accessibility (WCAG 2.2 AA)

Skip link, focus moves to the page on navigation, landmarks and headings per card, pills always carry text (colour is
never the only cue; contrast ≥ 4.5:1), facet buttons expose `aria-pressed`, grids open rows with Enter, charts have
`aria-label` summaries and a data-table alternative, and the lineage graph has a full table version with Select
buttons that drive the Selected dataset card.

## Layout

```
src/app/
  core/         config (runtime config.json), api (models, mutations, problem+json errors), auth (dev + MSAL, guards, interceptor), format
  shared/       pills, KPI tile, state view, page title, grid setup + cell renderers, charts, dialogs (request, new issue)
  layout/       shell: navy sidebar, top bar (title, "Synthetic demo data", user / persona menu)
  features/     login, catalogue, dataset, quality, lineage, issues, approvals, admin, misc
mock-api/       contract-shaped mock (Node, no deps)
docker/         nginx template + entrypoint script
e2e/            Playwright specs
```
