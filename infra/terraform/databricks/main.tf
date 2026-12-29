# Databricks workspace configuration (applied after ../platform, by the infra workflow):
#   - Unity Catalog storage credential (catalog access connector) + external locations on the lake
#   - catalog dt_<env> with schemas bronze, silver, gold, control (contract section 8)
#   - service credentials for the quality-engine and lakehouse managed identities (Entra tokens for the DataTrust API
#     audience and Azure SQL from job code: dbutils.credentials.getServiceCredentialsProvider("<name>"))
#   - secret scope backed by the platform Key Vault (bundle variable key_vault_scope)
#   - job cluster policy for the bundle jobs datatrust-quality-<env> and datatrust-lakehouse-<env>
# Assumes the workspace is attached to the region's Unity Catalog metastore (automatic for new workspaces).

terraform {
  required_version = ">= 1.9.0"
  required_providers {
    databricks = {
      source  = "databricks/databricks"
      version = "~> 1.149"
    }
  }
  backend "azurerm" {
    use_oidc         = true
    use_azuread_auth = true
  }
}

provider "databricks" {
  host      = var.workspace_url
  auth_type = "azure-cli" # the workflow signs in with OIDC (azure/login) first
}

variable "environment" {
  type = string
  validation {
    condition     = contains(["dev", "test", "prod"], var.environment)
    error_message = "environment must be dev, test or prod."
  }
}

variable "workspace_url" {
  description = "Databricks workspace URL (platform output databricks.workspace_url)."
  type        = string
}

variable "catalog_access_connector_id" {
  description = "Access connector with a system-assigned identity (platform output databricks.catalog_access_connector_id)."
  type        = string
}

variable "workloads_access_connector_id" {
  description = "Access connector holding the quality/lakehouse user-assigned identities (platform output databricks.workloads_access_connector_id)."
  type        = string
}

variable "workload_identity_ids" {
  description = "Resource IDs of the user-assigned identities: { quality = ..., lakehouse = ... } (platform output identities.*.id)."
  type = object({
    quality   = string
    lakehouse = string
  })
}

variable "lake" {
  description = "Lake URLs (platform output lake)."
  type = object({
    lake_url    = string
    landing_url = string
    catalog_url = string
  })
}

variable "key_vault_id" {
  description = "Key Vault resource ID (platform output key_vault_id)."
  type        = string
}

variable "key_vault_uri" {
  description = "Key Vault URI (platform output key_vault_uri)."
  type        = string
}

variable "job_principals" {
  description = <<-EOT
    Databricks principals the bundle jobs run as (service principal application IDs or group names), granted use of
    the catalog, the external locations and the service credentials. Empty = grant later.
  EOT
  type        = list(string)
  default     = []
}

variable "job_node_types" {
  description = "Node types the DataTrust job cluster policy allows."
  type        = list(string)
  default     = ["Standard_D4ds_v5", "Standard_D8ds_v5"]
}

variable "max_workers" {
  type    = number
  default = 4
}

locals {
  catalog = "dt_${var.environment}"
}

# ---------------------------------------------------------------- Unity Catalog storage
resource "databricks_storage_credential" "lake" {
  name    = "dt-${var.environment}-lake"
  comment = "DataTrust ${var.environment} lake via the catalog access connector (managed identity)"
  azure_managed_identity {
    access_connector_id = var.catalog_access_connector_id
  }
}

resource "databricks_external_location" "location" {
  for_each        = { lake = var.lake.lake_url, landing = var.lake.landing_url, catalog = var.lake.catalog_url }
  name            = "dt-${var.environment}-${each.key}"
  url             = each.value
  credential_name = databricks_storage_credential.lake.name
  comment         = "DataTrust ${var.environment} ${each.key}"
}

resource "databricks_catalog" "dt" {
  name         = local.catalog
  comment      = "DataTrust ${var.environment}: quality results, portal snapshots and the data office reporting model"
  storage_root = var.lake.catalog_url
  depends_on   = [databricks_external_location.location]
}

resource "databricks_schema" "layer" {
  for_each = {
    bronze  = "Append-only raw check results and portal snapshots (2-year retention)"
    silver  = "Standardised check results linked to datasets; samples masked or dropped"
    gold    = "Reporting model: facts and dimensions for the data office (Power BI)"
    control = "Publication control: blocked datasets, platform checks, job state"
  }
  catalog_name = databricks_catalog.dt.name
  name         = each.key
  comment      = each.value
}

# ---------------------------------------------------------------- service credentials (job identities)
resource "databricks_credential" "workload" {
  for_each = var.workload_identity_ids
  name     = "dt-${var.environment}-${each.key}"
  purpose  = "SERVICE"
  comment  = "DataTrust ${each.key} managed identity: tokens for the DataTrust API (Pipeline role) and Azure SQL"
  azure_managed_identity {
    access_connector_id = var.workloads_access_connector_id
    managed_identity_id = each.value
  }
}

# ---------------------------------------------------------------- grants for the job principals (optional)
resource "databricks_grants" "catalog" {
  count   = length(var.job_principals) > 0 ? 1 : 0
  catalog = databricks_catalog.dt.name
  dynamic "grant" {
    for_each = toset(var.job_principals)
    content {
      principal  = grant.value
      privileges = ["USE_CATALOG", "USE_SCHEMA", "CREATE_TABLE", "SELECT", "MODIFY"]
    }
  }
}

resource "databricks_grants" "external_location" {
  for_each          = length(var.job_principals) > 0 ? databricks_external_location.location : {}
  external_location = each.value.id
  dynamic "grant" {
    for_each = toset(var.job_principals)
    content {
      principal  = grant.value
      privileges = ["READ_FILES", "WRITE_FILES"]
    }
  }
}

resource "databricks_grants" "credential" {
  for_each   = length(var.job_principals) > 0 ? databricks_credential.workload : {}
  credential = each.value.name
  dynamic "grant" {
    for_each = toset(var.job_principals)
    content {
      principal  = grant.value
      privileges = ["ACCESS"]
    }
  }
}

# ---------------------------------------------------------------- secret scope backed by Key Vault
# Holds servicenow-*, teams-webhook-url and snowflake-scanner-private-key (set by an operator in Key Vault).
# The AzureDatabricks application reads the vault (Key Vault Secrets User, granted by ../platform).
# Note: creating a Key Vault-backed scope needs an Entra ID token (the workflow's azure-cli auth provides one).
resource "databricks_secret_scope" "kv" {
  name = "datatrust-kv"
  keyvault_metadata {
    resource_id = var.key_vault_id
    dns_name    = var.key_vault_uri
  }
}

# ---------------------------------------------------------------- job cluster policy
resource "databricks_cluster_policy" "jobs" {
  name = "datatrust-${var.environment}-jobs"
  definition = jsonencode({
    "node_type_id"            = { type = "allowlist", values = var.job_node_types, defaultValue = var.job_node_types[0] }
    "num_workers"             = { type = "range", minValue = 0, maxValue = var.max_workers }
    "autoscale.max_workers"   = { type = "range", maxValue = var.max_workers }
    "data_security_mode"      = { type = "fixed", value = "SINGLE_USER" }
    "spark_version"           = { type = "unlimited", defaultValue = "auto:latest-lts" }
    "custom_tags.app"         = { type = "fixed", value = "datatrust" }
    "custom_tags.environment" = { type = "fixed", value = var.environment }
  })
}

output "catalog" {
  value = databricks_catalog.dt.name
}

output "schemas" {
  value = [for s in databricks_schema.layer : s.name]
}

output "key_vault_scope" {
  value = databricks_secret_scope.kv.name
}

output "service_credentials" {
  value = { for k, c in databricks_credential.workload : k => c.name }
}

output "cluster_policy_id" {
  value = databricks_cluster_policy.jobs.id
}
