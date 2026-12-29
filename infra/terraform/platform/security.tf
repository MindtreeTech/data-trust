# Monitoring and assurance (design section 10): diagnostic settings to Log Analytics (Sentinel can be enabled on
# the workspace) and Microsoft Defender for Cloud plans.

locals {
  # resource key -> resource ID; every one sends all its logs (category group allLogs) to Log Analytics.
  diagnostics = merge(
    {
      keyvault   = azurerm_key_vault.main.id
      acr        = azurerm_container_registry.main.id
      search     = azurerm_search_service.main.id
      eventgrid  = azurerm_eventgrid_topic.quality.id
      lake-blob  = "${azurerm_storage_account.lake.id}/blobServices/default"
      adf        = azurerm_data_factory.main.id
      databricks = azurerm_databricks_workspace.main.id
    },
    var.enable_apim ? { apim = azurerm_api_management.main[0].id } : {},
    var.enable_front_door ? { frontdoor = azurerm_cdn_frontdoor_profile.main[0].id } : {},
    var.enable_firewall ? { firewall = azurerm_firewall.hub[0].id } : {},
    var.enable_purview ? { purview = azurerm_purview_account.main[0].id } : {},
  )
}

resource "azurerm_monitor_diagnostic_setting" "logs" {
  for_each                       = local.diagnostics
  name                           = "to-log-analytics"
  target_resource_id             = each.value
  log_analytics_workspace_id     = azurerm_log_analytics_workspace.main.id
  log_analytics_destination_type = each.key == "firewall" ? "Dedicated" : null # resource-specific AZFW* tables

  enabled_log {
    category_group = "allLogs"
  }
}

# ---------------------------------------------------------------- Defender for Cloud (subscription-wide)
resource "azurerm_security_center_subscription_pricing" "plan" {
  for_each      = var.enable_defender ? toset(var.defender_plans) : toset([])
  tier          = "Standard"
  resource_type = each.key
  subplan       = each.key == "StorageAccounts" ? "DefenderForStorageV2" : null
}
