#!/usr/bin/env bash
# Create the contained Entra ID database users for the DataTrust managed identities (Azure SQL is Entra-only):
#   id-<prefix>-<env>-backend    -> db_owner       (Flyway owns schemas dt and audit; DT_DB_AUTH=msi)
#   id-<prefix>-<env>-lakehouse  -> db_datareader  (bronze.portal_snapshot pulls, read-only)
# Idempotent. Users are created WITH SID (from the identity's client ID), so the SQL server needs no
# Microsoft Graph / Directory Readers permission.
#
#   sql-grant-identities.sh <environment> [runner-public-ip]
#
# With a runner IP (GitHub-hosted runners), the server's public endpoint is opened for that IP only while the
# script runs and closed again afterwards. Without it, run from inside the VNet (self-hosted runner / Bastion).
#
# Needs: az CLI logged in as the SQL Entra admin (the deployer identity by default, or a member of the admin group),
#        go-sqlcmd (https://github.com/microsoft/go-sqlcmd: `sqlcmd -G` = ActiveDirectoryDefault, uses the az login),
#        python3.
set -euo pipefail

env_name="${1:?usage: sql-grant-identities.sh <environment> [runner-public-ip]}"
runner_ip="${2:-}"
prefix="${DT_PREFIX:-dt}"
name="${prefix}-${env_name}"
data_rg="rg-${name}-data"
shared_rg="rg-${name}-shared"
database="DataTrust"
rule="gh-runner-sql-grant"

server=$(az resource list -g "$data_rg" --resource-type Microsoft.Sql/servers --query "[0].name" -o tsv)
[ -n "$server" ] || { echo "::error::No SQL server in $data_rg"; exit 1; }
fqdn="${server}.database.windows.net"

close_firewall() {
  if [ -n "$runner_ip" ]; then
    az sql server firewall-rule delete -g "$data_rg" -s "$server" -n "$rule" --output none 2>/dev/null || true
    az sql server update -g "$data_rg" -n "$server" --set publicNetworkAccess=Disabled --output none
    echo "Closed the public endpoint of $server"
  fi
}

if [ -n "$runner_ip" ]; then
  trap close_firewall EXIT
  az sql server update -g "$data_rg" -n "$server" --set publicNetworkAccess=Enabled --output none
  az sql server firewall-rule create -g "$data_rg" -s "$server" -n "$rule" \
    --start-ip-address "$runner_ip" --end-ip-address "$runner_ip" --output none
  echo "Opened $server for $runner_ip; waiting for the rule to apply"
  sleep 30
fi

sid_of() { python3 -c "import uuid,sys; print('0x' + uuid.UUID(sys.argv[1]).bytes_le.hex().upper())" "$1"; }

grant() {
  local identity="$1" role="$2" client_id sid
  client_id=$(az identity show -g "$shared_rg" -n "$identity" --query clientId -o tsv)
  sid=$(sid_of "$client_id")
  echo "Granting $role to $identity"
  sqlcmd -G -S "tcp:${fqdn},1433" -d "$database" -b -Q "
    IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = N'${identity}')
      CREATE USER [${identity}] WITH SID = ${sid}, TYPE = E;
    IF IS_ROLEMEMBER(N'${role}', N'${identity}') = 0
      ALTER ROLE [${role}] ADD MEMBER [${identity}];"
}

grant "id-${name}-backend" db_owner
grant "id-${name}-lakehouse" db_datareader

[ -n "${GITHUB_STEP_SUMMARY:-}" ] && {
  echo "### Azure SQL users (${env_name})"
  echo "- \`id-${name}-backend\`: db_owner"
  echo "- \`id-${name}-lakehouse\`: db_datareader"
} >> "$GITHUB_STEP_SUMMARY"
echo "Done"
