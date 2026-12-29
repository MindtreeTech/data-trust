#!/usr/bin/env bash
# Grant Microsoft Purview data-plane roles on the root collection (Purview roles are not Azure RBAC):
#   backend managed identity  (id-<prefix>-<env>-backend) -> Data Reader  (CATALOG_SOURCE=purview: metadata + lineage)
#   Data Factory identity     (adf-...)                   -> Data Curator (pipeline lineage push)
# Idempotent. The caller must be a root collection admin (the identity that created the account is one).
#
#   purview-roles.sh <environment> [--open-public]
#
# The account is private (public network disabled). Run from inside the VNet, or pass --open-public to enable
# the public endpoint for the duration of the script (Entra authentication still applies); it is disabled again
# on exit.
#
# Needs: az CLI logged in, jq.
set -euo pipefail

env_name="${1:?usage: purview-roles.sh <environment> [--open-public]}"
open_public="${2:-}"
prefix="${DT_PREFIX:-dt}"
name="${prefix}-${env_name}"
data_rg="rg-${name}-data"
shared_rg="rg-${name}-shared"
api="2021-07-01"

account=$(az resource list -g "$data_rg" --resource-type Microsoft.Purview/accounts --query "[0].name" -o tsv)
if [ -z "$account" ]; then
  echo "No Purview account in $data_rg (enable_purview = false?); nothing to do."
  exit 0
fi
account_id=$(az resource list -g "$data_rg" --resource-type Microsoft.Purview/accounts --query "[0].id" -o tsv)

set_public() {
  az resource update --ids "$account_id" --set properties.publicNetworkAccess="$1" --output none
}
if [ "$open_public" = "--open-public" ]; then
  trap 'set_public Disabled; echo "Purview public endpoint disabled again"' EXIT
  set_public Enabled
  sleep 30
fi

backend_oid=$(az identity show -g "$shared_rg" -n "id-${name}-backend" --query principalId -o tsv)
adf_oid=$(az resource list -g "$data_rg" --resource-type Microsoft.DataFactory/factories --query "[0].identity.principalId" -o tsv)

token=$(az account get-access-token --resource https://purview.azure.net --query accessToken -o tsv)
base="https://${account}.purview.azure.com/policystore/metadataPolicies"

policy=$(curl -fsS -H "Authorization: Bearer $token" "${base}?api-version=${api}" |
  jq -c --arg acct "$account" '.values[] | select(.properties.collection.referenceName == $acct)')
policy_id=$(jq -r .id <<< "$policy")

add_member() { # <policy json> <role> <object id>
  jq -c --arg rule "purviewmetadatarole_builtin_${2}:${account}" --arg oid "$3" '
    .properties.attributeRules |= map(
      if .id == $rule then
        .dnfCondition[0] |= map(
          if .attributeName == "principal.microsoft.id"
          then .attributeValueIncludedIn = ((.attributeValueIncludedIn // []) + [$oid] | unique)
          else . end)
      else . end)' <<< "$1"
}

policy=$(add_member "$policy" "data-reader" "$backend_oid")
[ -n "$adf_oid" ] && policy=$(add_member "$policy" "data-curator" "$adf_oid")

curl -fsS -X PUT -H "Authorization: Bearer $token" -H "Content-Type: application/json" \
  "${base}/${policy_id}?api-version=${api}" -d "$policy" > /dev/null
echo "Purview root collection roles updated on $account (backend: Data Reader; Data Factory: Data Curator)"
