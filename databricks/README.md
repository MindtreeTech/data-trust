# DataTrust Databricks Asset Bundle

`databricks.yml` deploys two jobs per target (`dev`, `test`, `prod`):

| Job | Wheel | Schedule | What |
|---|---|---|---|
| `datatrust-quality-<env>` | `../quality-engine` → `dt-quality run --once` (`ENGINE_MODE=databricks`, GX on Spark) | hourly (Australia/Sydney); pipelines may also run it after each load | validate + sync rules, run checks, post results, write Bronze JSONL and blocked-publication control files, then **trigger** the lakehouse job |
| `datatrust-lakehouse-<env>` | `../lakehouse` → `dt-lakehouse run --once` | daily 02:30 + after every quality run (queued) | Bronze → Silver → Gold, platform checks; the scheduled run (`{{job.trigger.type}}` = periodic) also applies retention/VACUUM |

Variables (passed by `deploy-apps`): `catalog` (`dt_<env>`), `api_url`, `api_audience`, `lake_root`
(`abfss://lake@<storage>.dfs.core.windows.net`), `key_vault_scope` (`datatrust-kv`).

Identity: no secrets. The jobs use Unity Catalog **service credentials** `dt-<env>-quality` and `dt-<env>-lakehouse`
(managed identities created by `infra/`) through `dbutils.credentials.getServiceCredentialsProvider(...)`:
the quality engine gets a token for `api_audience` (app role `Pipeline`); the lakehouse gets an Azure SQL token
(`https://database.windows.net/.default`) for its read-only portal snapshot. The only Key Vault value read is
`sql-server-fqdn` (via the `key_vault_scope` secret scope).

Clusters: DBR 17.3 LTS, `Standard_D4ds_v5`, dedicated (single-user) access mode. `dev` runs single-node (driver only);
`test` 1 worker; `prod` 2 workers.

Monitored data on Databricks: rule sources `type: sql` are read as `<catalog>.<schema>.<table>` (or `uc_table` in the
rule file); file sources under `${lake_root}/estate/`.

```bash
cd databricks
databricks bundle validate -t dev --var api_url=https://example --var api_audience=api://datatrust-dev --var lake_root=abfss://lake@x.dfs.core.windows.net
databricks bundle deploy -t dev ...
```
