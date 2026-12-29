# Monitoring, identities, Key Vault, container registry and private endpoints (design sections 10 and 11).

# ---------------------------------------------------------------- monitoring
resource "azurerm_log_analytics_workspace" "main" {
  name                = "log-${local.name}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["shared"].name
  sku                 = "PerGB2018"
  retention_in_days   = var.log_retention_days
  tags                = local.tags
}

resource "azurerm_application_insights" "main" {
  name                = "appi-${local.name}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["shared"].name
  workspace_id        = azurerm_log_analytics_workspace.main.id
  application_type    = "java"
  tags                = local.tags
}

# ---------------------------------------------------------------- identities (one per workload, least privilege)
#   backend:   Container App: Azure SQL (db_owner for Flyway), Key Vault secrets, AI Search, Event Grid, Purview reader
#   web:       Container App: pulls its image only
#   quality:   Databricks quality engine (UC service credential): lake Bronze/control, calls the API as Pipeline
#   lakehouse: Databricks lakehouse jobs (UC service credential): lake, read-only Azure SQL
resource "azurerm_user_assigned_identity" "workload" {
  for_each            = toset(["backend", "web", "quality", "lakehouse"])
  name                = "id-${local.name}-${each.key}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["shared"].name
  tags                = local.tags
}

# ---------------------------------------------------------------- Key Vault
resource "azurerm_key_vault" "main" {
  name                          = "kv-${local.compact}"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["shared"].name
  tenant_id                     = data.azurerm_client_config.current.tenant_id
  sku_name                      = "standard"
  rbac_authorization_enabled    = true
  purge_protection_enabled      = local.is_prod
  soft_delete_retention_days    = local.is_prod ? 90 : 7
  public_network_access_enabled = true # firewall below: deny all except trusted services and the deployment runner
  tags                          = local.tags

  network_acls {
    default_action = "Deny"
    bypass         = "AzureServices" # also lets the Databricks Key Vault-backed secret scope read secrets
    ip_rules       = var.deployer_ip_ranges
  }

  lifecycle {
    # The workflows add the runner IP before each run and remove it afterwards (infra/scripts/kv-firewall.sh).
    ignore_changes = [network_acls[0].ip_rules]
  }
}

resource "azurerm_role_assignment" "kv_deployer" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets Officer"
  principal_id         = data.azurerm_client_config.current.object_id
}

resource "azurerm_role_assignment" "kv_backend" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets User"
  principal_id         = azurerm_user_assigned_identity.workload["backend"].principal_id
  principal_type       = "ServicePrincipal"
}

# The Databricks Key Vault-backed secret scope reads secrets as the AzureDatabricks first-party application.
data "azuread_service_principal" "azure_databricks" {
  client_id = "2ff814a6-3304-4ab8-85cb-cd0e6f879c1d" # AzureDatabricks (well-known)
}

resource "azurerm_role_assignment" "kv_databricks" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets User"
  principal_id         = data.azuread_service_principal.azure_databricks.object_id
  principal_type       = "ServicePrincipal"
}

# RBAC changes take a short while to reach the Key Vault data plane.
resource "time_sleep" "kv_rbac" {
  depends_on      = [azurerm_role_assignment.kv_deployer]
  create_duration = "60s"
}

# Integration secrets are NOT in code or pipeline variables (design section 10): Terraform creates placeholders
# and an operator sets the real values once, e.g.
#   az keyvault secret set --vault-name <kv> --name servicenow-password --value '<value>'
# Terraform never overwrites them afterwards.
locals {
  placeholder_secrets = ["servicenow-user", "servicenow-password", "teams-webhook-url", "snowflake-scanner-private-key"]
}

resource "azurerm_key_vault_secret" "placeholder" {
  for_each     = toset(local.placeholder_secrets)
  name         = each.key
  value        = "not-set"
  key_vault_id = azurerm_key_vault.main.id
  content_type = "text/plain"
  depends_on   = [time_sleep.kv_rbac]

  lifecycle {
    ignore_changes = [value, content_type, tags]
  }
}

# ---------------------------------------------------------------- container registry
resource "azurerm_container_registry" "main" {
  name                          = "acr${local.compact}"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["shared"].name
  sku                           = "Premium" # private endpoint
  admin_enabled                 = false
  public_network_access_enabled = var.acr_public_network_access
  network_rule_bypass_option    = "AzureServices"
  retention_policy_in_days      = 7
  zone_redundancy_enabled       = local.is_prod
  tags                          = local.tags

  dynamic "georeplications" {
    for_each = local.is_prod ? [var.dr_location] : []
    content {
      location = georeplications.value
      tags     = local.tags
    }
  }
}

resource "azurerm_role_assignment" "acr_pull" {
  for_each             = toset(["backend", "web"])
  scope                = azurerm_container_registry.main.id
  role_definition_name = "AcrPull"
  principal_id         = azurerm_user_assigned_identity.workload[each.key].principal_id
  principal_type       = "ServicePrincipal"
}

resource "azurerm_role_assignment" "acr_push" {
  scope                = azurerm_container_registry.main.id
  role_definition_name = "AcrPush"
  principal_id         = data.azurerm_client_config.current.object_id
}

# ---------------------------------------------------------------- private endpoints (all PaaS services)
locals {
  private_endpoints = merge(
    {
      keyvault   = { id = azurerm_key_vault.main.id, subresource = "vault", subnet = "app_pe", zone = "keyvault" }
      acr        = { id = azurerm_container_registry.main.id, subresource = "registry", subnet = "app_pe", zone = "acr" }
      sql        = { id = azurerm_mssql_server.main.id, subresource = "sqlServer", subnet = "app_pe", zone = "sql" }
      search     = { id = azurerm_search_service.main.id, subresource = "searchService", subnet = "app_pe", zone = "search" }
      eventgrid  = { id = azurerm_eventgrid_topic.quality.id, subresource = "topic", subnet = "app_pe", zone = "eventgrid" }
      lake-dfs   = { id = azurerm_storage_account.lake.id, subresource = "dfs", subnet = "data_pe", zone = "dfs" }
      lake-blob  = { id = azurerm_storage_account.lake.id, subresource = "blob", subnet = "data_pe", zone = "blob" }
      lake-queue = { id = azurerm_storage_account.lake.id, subresource = "queue", subnet = "data_pe", zone = "queue" }
    },
    var.enable_purview ? {
      purview-account = { id = azurerm_purview_account.main[0].id, subresource = "account", subnet = "data_pe", zone = "purview" }
      purview-portal  = { id = azurerm_purview_account.main[0].id, subresource = "portal", subnet = "data_pe", zone = "purview_portal" }
    } : {}
  )
}

resource "azurerm_private_endpoint" "pe" {
  for_each            = local.private_endpoints
  name                = "pe-${local.name}-${each.key}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  subnet_id           = azurerm_subnet.subnet[each.value.subnet].id
  tags                = local.tags

  private_service_connection {
    name                           = "psc-${each.key}"
    private_connection_resource_id = each.value.id
    subresource_names              = [each.value.subresource]
    is_manual_connection           = false
  }

  private_dns_zone_group {
    name                 = "default"
    private_dns_zone_ids = [azurerm_private_dns_zone.zone[each.value.zone].id]
  }
}

# ---------------------------------------------------------------- Snowflake Private Link (external service, optional)
resource "azurerm_private_endpoint" "snowflake" {
  count               = var.snowflake_private_link != null ? 1 : 0
  name                = "pe-${local.name}-snowflake"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  subnet_id           = azurerm_subnet.subnet["data_pe"].id
  tags                = local.tags

  private_service_connection {
    name                              = "psc-snowflake"
    private_connection_resource_alias = var.snowflake_private_link.service_alias
    is_manual_connection              = true # approved on the Snowflake side (support request)
    request_message                   = "DataTrust ${var.environment} quality engine"
  }
}

resource "azurerm_private_dns_zone" "snowflake" {
  count               = var.snowflake_private_link != null ? 1 : 0
  name                = "privatelink.snowflakecomputing.com"
  resource_group_name = azurerm_resource_group.rg["network"].name
  tags                = local.tags
}

resource "azurerm_private_dns_a_record" "snowflake" {
  for_each            = var.snowflake_private_link != null ? toset(var.snowflake_private_link.hostnames) : toset([])
  name                = trimsuffix(each.key, ".privatelink.snowflakecomputing.com")
  zone_name           = azurerm_private_dns_zone.snowflake[0].name
  resource_group_name = azurerm_resource_group.rg["network"].name
  ttl                 = 300
  records             = [azurerm_private_endpoint.snowflake[0].private_service_connection[0].private_ip_address]
}

resource "azurerm_private_dns_zone_virtual_network_link" "snowflake" {
  for_each              = var.snowflake_private_link != null ? azurerm_virtual_network.vnet : {}
  name                  = "link-${each.key}"
  resource_group_name   = azurerm_resource_group.rg["network"].name
  private_dns_zone_name = azurerm_private_dns_zone.snowflake[0].name
  virtual_network_id    = each.value.id
}
