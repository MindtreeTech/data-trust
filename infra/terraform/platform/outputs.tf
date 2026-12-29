# Consumed by the workflows (terraform output -json), ../databricks and the scripts. No secrets.

output "environment" {
  value = var.environment
}

output "location" {
  value = var.location
}

output "resource_groups" {
  value = { for k, rg in azurerm_resource_group.rg : k => rg.name }
}

output "acr_name" {
  value = azurerm_container_registry.main.name
}

output "acr_login_server" {
  value = azurerm_container_registry.main.login_server
}

output "key_vault_name" {
  value = azurerm_key_vault.main.name
}

output "key_vault_id" {
  value = azurerm_key_vault.main.id
}

output "key_vault_uri" {
  value = azurerm_key_vault.main.vault_uri
}

output "container_apps" {
  value = {
    backend = azurerm_container_app.backend.name
    web     = azurerm_container_app.web.name
  }
}

output "container_app_environment_id" {
  value = azurerm_container_app_environment.main.id
}

output "backend_internal_url" {
  value = "https://${azurerm_container_app.backend.ingress[0].fqdn}"
}

output "api_url" {
  description = "URL the Databricks jobs use for the DataTrust API (APIM gateway when enabled), contract bundle variable api_url."
  value       = var.enable_apim ? "${azurerm_api_management.main[0].gateway_url}/api" : "https://${azurerm_container_app.backend.ingress[0].fqdn}/api"
}

output "portal_url" {
  value = local.portal_url
}

output "sql" {
  value = {
    server_name = azurerm_mssql_server.main.name
    server_fqdn = azurerm_mssql_server.main.fully_qualified_domain_name
    database    = azurerm_mssql_database.main.name
  }
}

output "search_endpoint" {
  value = "https://${azurerm_search_service.main.name}.search.windows.net"
}

output "eventgrid_endpoint" {
  value = azurerm_eventgrid_topic.quality.endpoint
}

output "purview" {
  value = {
    enabled  = var.enable_purview
    name     = try(azurerm_purview_account.main[0].name, null)
    endpoint = local.purview_endpoint
  }
}

output "identities" {
  description = "User-assigned identities: name, client ID and principal (object) ID."
  value = { for k, id in azurerm_user_assigned_identity.workload : k => {
    id           = id.id
    name         = id.name
    client_id    = id.client_id
    principal_id = id.principal_id
  } }
}

output "lake" {
  value = {
    storage_account_name = azurerm_storage_account.lake.name
    storage_account_id   = azurerm_storage_account.lake.id
    lake_root            = local.lake_root
    lake_url             = "${local.lake_root}/"
    landing_url          = "abfss://landing@${azurerm_storage_account.lake.name}.dfs.core.windows.net/"
    catalog_url          = "abfss://catalog@${azurerm_storage_account.lake.name}.dfs.core.windows.net/"
  }
}

output "databricks" {
  value = {
    workspace_url                 = "https://${azurerm_databricks_workspace.main.workspace_url}"
    workspace_id                  = azurerm_databricks_workspace.main.id
    catalog_access_connector_id   = azurerm_databricks_access_connector.catalog.id
    workloads_access_connector_id = azurerm_databricks_access_connector.workloads.id
  }
}

output "data_factory_name" {
  value = azurerm_data_factory.main.name
}

output "firewall_name" {
  value = try(azurerm_firewall.hub[0].name, null)
}

output "entra" {
  value = {
    tenant_id     = local.entra.tenant_id
    api_audience  = local.entra.api_audience
    api_scope     = "${local.entra.api_audience}/access_as_user"
    spa_client_id = local.entra.spa_client_id
  }
}
