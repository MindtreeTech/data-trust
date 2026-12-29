#!/usr/bin/env bash
# Stop, start or report the pay-per-use compute of one DataTrust environment.
#
#   env-power.sh stop|start|status <environment>
#
# What it touches (everything else keeps running; see "not stoppable" below):
#   - Container Apps datatrust-backend, datatrust-web  -> stop/start (stopped apps are not billed)
#   - Databricks jobs datatrust-quality-<env>,
#     datatrust-lakehouse-<env>                         -> schedules paused + runs cancelled / unpaused
#   - Data Factory triggers (all in the factory)        -> stop / start (start: only those Terraform activates)
#   - Azure SQL serverless                              -> nothing to call: auto-pauses after 60 idle minutes
#                                                          once the above are stopped (status is reported)
#   - Azure Firewall (only with FIREWALL_DEALLOCATE=1)  -> deallocated / re-allocated (keeps config + public IP;
#                                                          spoke traffic and Container Apps outbound stop while
#                                                          deallocated, so it is opt-in)
# Not stoppable, billed while the environment exists: API Management, Front Door, AI Search, Purview, VPN gateway,
# Bastion, NAT gateway, private endpoints, storage, Log Analytics. Use "Destroy dev" for those.
#
# Needs: az CLI logged in, databricks CLI, jq.
# Names follow the platform stack: rg-<prefix>-<env>-app / -data / -network, dbw-<prefix>-<env>, afw-<prefix>-<env>.
set -euo pipefail

action="${1:?usage: env-power.sh stop|start|status <environment>}"
env_name="${2:?usage: env-power.sh stop|start|status <environment>}"
prefix="${DT_PREFIX:-dt}"
name="${prefix}-${env_name}"
app_rg="rg-${name}-app"
data_rg="rg-${name}-data"
net_rg="rg-${name}-network"
aca_api="2024-03-01"
adf_api="2018-06-01"
apps=("datatrust-backend" "datatrust-web")
jobs=("datatrust-quality-${env_name}" "datatrust-lakehouse-${env_name}")
# Triggers Terraform creates activated; only these are started again (others stay as an operator left them).
adf_managed_triggers=("tr_ingest_landing")

case "$action" in stop | start | status) ;; *) echo "unknown action: $action" >&2; exit 2 ;; esac

summary() { [ -n "${GITHUB_STEP_SUMMARY:-}" ] && echo "$*" >> "$GITHUB_STEP_SUMMARY"; echo "$*"; }

if [ "$(az group exists -n "$app_rg")" != "true" ]; then
  echo "::error::Resource group $app_rg not found: is environment '$env_name' deployed?"
  exit 1
fi

sub=$(az account show --query id -o tsv)

summary "### ${action^} \`${env_name}\`"
summary ""
summary "| Component | Resource | State |"
summary "|---|---|---|"

# ------------------------------------------------------------------ Container Apps
want=""; [ "$action" = stop ] && want="Stopped"; [ "$action" = start ] && want="Running"
for app in "${apps[@]}"; do
  id="/subscriptions/${sub}/resourceGroups/${app_rg}/providers/Microsoft.App/containerApps/${app}"
  if ! az resource show --ids "$id" --api-version "$aca_api" --output none 2>/dev/null; then
    summary "| Container app | ${app} | not found |"
    continue
  fi
  case "$action" in
    stop) az rest --method post --url "${id}/stop?api-version=${aca_api}" --output none ;;
    start) az rest --method post --url "${id}/start?api-version=${aca_api}" --output none ;;
  esac
done
# stop/start are long-running; poll until every app reports the target state (max ~10 min).
for app in "${apps[@]}"; do
  id="/subscriptions/${sub}/resourceGroups/${app_rg}/providers/Microsoft.App/containerApps/${app}"
  az resource show --ids "$id" --api-version "$aca_api" --output none 2>/dev/null || continue
  state=""
  for _ in $(seq 1 40); do
    state=$(az resource show --ids "$id" --api-version "$aca_api" --query properties.runningStatus -o tsv 2>/dev/null || echo unknown)
    { [ -z "$want" ] || [ "$state" = "$want" ]; } && break
    sleep 15
  done
  summary "| Container app | ${app} | ${state} |"
  if [ -n "$want" ] && [ "$state" != "$want" ]; then
    echo "::warning::${app} is '$state', expected '$want'"
  fi
done

# ------------------------------------------------------------------ Data Factory triggers
adf_id=$(az resource list -g "$data_rg" --resource-type Microsoft.DataFactory/factories --query "[0].id" -o tsv 2>/dev/null || true)
if [ -n "$adf_id" ]; then
  triggers=$(az rest --method get --url "${adf_id}/triggers?api-version=${adf_api}" --query "value[].name" -o tsv 2>/dev/null || true)
  [ -z "$triggers" ] && summary "| Data Factory trigger | ${adf_id##*/} | none defined |"
  for trigger in $triggers; do
    turl="${adf_id}/triggers/${trigger}"
    case "$action" in
      stop) az rest --method post --url "${turl}/stop?api-version=${adf_api}" --output none || true ;;
      start)
        if printf '%s\n' "${adf_managed_triggers[@]}" | grep -qx "$trigger"; then
          az rest --method post --url "${turl}/start?api-version=${adf_api}" --output none || true
        fi
        ;;
    esac
    state=$(az rest --method get --url "${turl}?api-version=${adf_api}" --query properties.runtimeState -o tsv)
    summary "| Data Factory trigger | ${adf_id##*/}/${trigger} | $state |"
  done
else
  summary "| Data Factory trigger | (no factory in $data_rg) | not found |"
fi

# ------------------------------------------------------------------ Databricks jobs (Asset Bundle)
dbw_url=$(az resource show -g "$data_rg" -n "dbw-${name}" --resource-type Microsoft.Databricks/workspaces \
  --query properties.workspaceUrl -o tsv 2>/dev/null || true)
if [ -n "$dbw_url" ] && command -v databricks > /dev/null; then
  export DATABRICKS_HOST="https://${dbw_url}" DATABRICKS_AUTH_TYPE=azure-cli
  for job_name in "${jobs[@]}"; do
    job=$(databricks jobs list --name "$job_name" -o json |
      jq -c '(if type == "array" then . else (.jobs // []) end) | .[0] // empty')
    if [ -z "$job" ]; then
      summary "| Databricks job | $job_name | not deployed |"
      continue
    fi
    job_id=$(jq -r .job_id <<< "$job")
    settings=$(databricks jobs get "$job_id" -o json | jq -c .settings)
    # Pause whichever trigger kind the bundle uses: schedule (cron), trigger (file arrival / table update / periodic)
    # or continuous.
    case "$action" in
      stop | start)
        status=$([ "$action" = stop ] && echo PAUSED || echo UNPAUSED)
        new=$(jq -c --arg s "$status" '
          {} + (if .schedule then {schedule: (.schedule + {pause_status: $s})} else {} end)
             + (if .trigger then {trigger: (.trigger + {pause_status: $s})} else {} end)
             + (if .continuous then {continuous: (.continuous + {pause_status: $s})} else {} end)' <<< "$settings")
        if [ "$new" != "{}" ]; then
          databricks jobs update --json "$(jq -cn --argjson id "$job_id" --argjson s "$new" '{job_id: $id, new_settings: $s}')"
        fi
        [ "$action" = stop ] && databricks jobs cancel-all-runs --json "{\"job_id\": ${job_id}}"
        ;;
    esac
    state=$(databricks jobs get "$job_id" -o json |
      jq -r '.settings | [.schedule.pause_status, .trigger.pause_status, .continuous.pause_status] | map(select(. != null)) | if length == 0 then "manual only" else join(",") end')
    summary "| Databricks job | $job_name ($job_id) | $state |"
  done
else
  summary "| Databricks jobs | ${jobs[*]} | workspace or CLI not available |"
fi

# ------------------------------------------------------------------ Azure Firewall (opt-in deallocation)
fw="afw-${name}"
if az network firewall show -g "$net_rg" -n "$fw" --output none 2>/dev/null; then
  if [ "${FIREWALL_DEALLOCATE:-0}" = "1" ]; then
    # Same as Azure PowerShell $fw.Deallocate() / $fw.Allocate(): PUT the firewall with no / one IP configuration.
    fw_url="https://management.azure.com/subscriptions/${sub}/resourceGroups/${net_rg}/providers/Microsoft.Network/azureFirewalls/${fw}?api-version=2024-05-01"
    body=$(az rest --method get --url "$fw_url")
    case "$action" in
      stop)
        if [ "$(jq '.properties.ipConfigurations | length' <<< "$body")" != "0" ]; then
          az rest --method put --url "$fw_url" --output none \
            --body "$(jq -c '.properties.ipConfigurations = [] | del(.etag)' <<< "$body")"
        fi
        ;;
      start)
        if [ "$(jq '.properties.ipConfigurations | length' <<< "$body")" = "0" ]; then
          base="/subscriptions/${sub}/resourceGroups/${net_rg}/providers/Microsoft.Network"
          az rest --method put --url "$fw_url" --output none --body "$(jq -c \
            --arg subnet "${base}/virtualNetworks/vnet-${name}-hub/subnets/AzureFirewallSubnet" \
            --arg pip "${base}/publicIPAddresses/pip-${name}-afw" \
            '.properties.ipConfigurations = [{name: "ipconfig", properties: {subnet: {id: $subnet}, publicIPAddress: {id: $pip}}}] | del(.etag)' <<< "$body")"
        fi
        ;;
    esac
  fi
  ipconf=$(az network firewall show -g "$net_rg" -n "$fw" --query 'ipConfigurations[0].privateIPAddress' -o tsv 2>/dev/null || true)
  [ -n "$ipconf" ] && state="Allocated ($ipconf)" || state="Deallocated"
  summary "| Azure Firewall | $fw | $state$([ "${FIREWALL_DEALLOCATE:-0}" = "1" ] || echo ' (set FIREWALL_DEALLOCATE=1 to stop/start it)') |"
fi

# ------------------------------------------------------------------ Azure SQL (report only)
sql_server=$(az resource list -g "$data_rg" --resource-type Microsoft.Sql/servers --query "[0].name" -o tsv 2>/dev/null || true)
if [ -n "$sql_server" ]; then
  state=$(az sql db show -g "$data_rg" -s "$sql_server" -n DataTrust --query status -o tsv 2>/dev/null || echo unknown)
  summary "| Azure SQL | $sql_server/DataTrust | $state (serverless auto-pauses after 60 idle min; resumes on first connection) |"
fi

summary ""
summary "Still billed while the environment exists: API Management, Front Door, AI Search, Purview, NAT gateway, private endpoints, storage, monitoring (and Firewall/VPN gateway/Bastion when enabled)."
