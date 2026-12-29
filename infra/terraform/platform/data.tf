# Data services: Azure SQL (workflow + scores), Azure AI Search (catalogue index), Event Grid (quality events),
# Microsoft Purview (metadata + lineage), ADLS Gen2 (Delta lake), Data Factory, Databricks (quality engine + lakehouse).
# DataTrust stores no business data: only results and workflow records (design section 3).

# ---------------------------------------------------------------- Azure SQL (Entra-only authentication)
resource "azurerm_mssql_server" "main" {
  name                          = "sql-${local.compact}"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["data"].name
  version                       = "12.0"
  minimum_tls_version           = "1.2"
  public_network_access_enabled = false # infra/scripts/sql-grant-identities.sh opens it briefly for GitHub-hosted runners
  tags                          = local.tags

  azuread_administrator {
    login_username = local.sql_entra_admin.login_username
    object_id      = local.sql_entra_admin.object_id
    # No SQL logins: the backend (DT_DB_AUTH=msi) and the lakehouse use managed identities,
    # created as contained users by infra/scripts/sql-grant-identities.sh.
    azuread_authentication_only = true
  }

  identity {
    type = "SystemAssigned"
  }

  lifecycle {
    ignore_changes = [public_network_access_enabled] # toggled by sql-grant-identities.sh; always left Disabled
  }
}

resource "azurerm_mssql_database" "main" {
  name                        = "DataTrust"
  server_id                   = azurerm_mssql_server.main.id
  sku_name                    = var.sql_sku
  max_size_gb                 = var.sql_max_size_gb
  auto_pause_delay_in_minutes = startswith(var.sql_sku, "GP_S_") ? 60 : null
  min_capacity                = startswith(var.sql_sku, "GP_S_") ? 0.5 : null
  zone_redundant              = local.is_prod && !startswith(var.sql_sku, "GP_S_")
  storage_account_type        = local.is_prod ? "Geo" : "Local" # geo-redundant backups restore to australiasoutheast
  tags                        = local.tags

  short_term_retention_policy {
    retention_days = local.is_prod ? 35 : 7
  }

  dynamic "long_term_retention_policy" {
    for_each = local.is_prod ? [1] : []
    content {
      weekly_retention  = "P8W"
      monthly_retention = "P12M"
    }
  }
}

resource "azurerm_mssql_server_extended_auditing_policy" "main" {
  server_id              = azurerm_mssql_server.main.id
  log_monitoring_enabled = true
}

resource "azurerm_monitor_diagnostic_setting" "sql_audit" {
  # Server audit events go to Log Analytics (and on to Sentinel) through the master database.
  name                       = "audit-to-log-analytics"
  target_resource_id         = "${azurerm_mssql_server.main.id}/databases/master"
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id

  enabled_log {
    category = "SQLSecurityAuditEvents"
  }

  depends_on = [azurerm_mssql_server_extended_auditing_policy.main]
}

# ---------------------------------------------------------------- Azure AI Search (catalogue index, created by the backend)
resource "azurerm_search_service" "main" {
  name                          = "srch-${local.compact}"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["data"].name
  sku                           = var.search_sku
  replica_count                 = local.is_prod ? 2 : 1
  partition_count               = 1
  public_network_access_enabled = false
  local_authentication_enabled  = false # Entra ID (managed identity) only
  semantic_search_sku           = var.search_sku == "free" ? null : "free"
  tags                          = local.tags

  identity {
    type = "SystemAssigned"
  }
}

resource "azurerm_role_assignment" "search_backend" {
  # Index Data Contributor: push documents; Service Contributor: create/update the index definition.
  for_each             = toset(["Search Index Data Contributor", "Search Service Contributor"])
  scope                = azurerm_search_service.main.id
  role_definition_name = each.key
  principal_id         = azurerm_user_assigned_identity.workload["backend"].principal_id
  principal_type       = "ServicePrincipal"
}

# ---------------------------------------------------------------- Event Grid (quality events, CloudEvents 1.0)
resource "azurerm_eventgrid_topic" "quality" {
  name                          = "evgt-${local.name}-quality"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["data"].name
  input_schema                  = "CloudEventSchemaV1_0" # backend outbox: DataTrust.Quality.CheckFailed, ...
  local_auth_enabled            = false                  # senders use Entra ID (EventGrid Data Sender)
  public_network_access_enabled = false
  tags                          = local.tags

  identity {
    type = "SystemAssigned"
  }
}

resource "azurerm_role_assignment" "eventgrid_backend" {
  scope                = azurerm_eventgrid_topic.quality.id
  role_definition_name = "EventGrid Data Sender"
  principal_id         = azurerm_user_assigned_identity.workload["backend"].principal_id
  principal_type       = "ServicePrincipal"
}

# Placeholder consumer: every quality event lands in the "quality-events" queue on the lake account, delivered
# with the topic's managed identity. Replace or add subscriptions (Logic Apps, Functions, Teams flows) as needed.
resource "azurerm_storage_queue" "quality_events" {
  count              = var.enable_quality_events_queue ? 1 : 0
  name               = "quality-events"
  storage_account_id = azurerm_storage_account.lake.id
}

resource "azurerm_role_assignment" "eventgrid_queue_sender" {
  count                = var.enable_quality_events_queue ? 1 : 0
  scope                = azurerm_storage_account.lake.id
  role_definition_name = "Storage Queue Data Message Sender"
  principal_id         = azurerm_eventgrid_topic.quality.identity[0].principal_id
  principal_type       = "ServicePrincipal"
}

resource "azurerm_eventgrid_event_subscription" "quality_queue" {
  count                 = var.enable_quality_events_queue ? 1 : 0
  name                  = "quality-events-to-queue"
  scope                 = azurerm_eventgrid_topic.quality.id
  event_delivery_schema = "CloudEventSchemaV1_0"

  delivery_identity {
    type = "SystemAssigned"
  }

  storage_queue_endpoint {
    storage_account_id = azurerm_storage_account.lake.id
    queue_name         = azurerm_storage_queue.quality_events[0].name
  }

  retry_policy {
    max_delivery_attempts = 30
    event_time_to_live    = 1440
  }

  depends_on = [azurerm_role_assignment.eventgrid_queue_sender]
}

# ---------------------------------------------------------------- Microsoft Purview (optional: enable_purview)
resource "azurerm_purview_account" "main" {
  count                       = var.enable_purview ? 1 : 0
  name                        = "pview-${local.compact}"
  location                    = var.location
  resource_group_name         = azurerm_resource_group.rg["data"].name
  managed_resource_group_name = "rg-${local.name}-purview-managed"
  public_network_enabled      = false # account + portal through private endpoints (shared.tf)
  managed_event_hub_enabled   = false
  tags                        = local.tags

  identity {
    type = "SystemAssigned"
  }
}

# Purview scans the lake with its managed identity (data-plane collection roles: infra/scripts/purview-roles.sh).
resource "azurerm_role_assignment" "lake_purview" {
  count                = var.enable_purview ? 1 : 0
  scope                = azurerm_storage_account.lake.id
  role_definition_name = "Storage Blob Data Reader"
  principal_id         = azurerm_purview_account.main[0].identity[0].principal_id
  principal_type       = "ServicePrincipal"
}

# ---------------------------------------------------------------- ADLS Gen2 lake
resource "azurerm_storage_account" "lake" {
  name                            = "st${local.compact}lake"
  location                        = var.location
  resource_group_name             = azurerm_resource_group.rg["data"].name
  account_kind                    = "StorageV2"
  account_tier                    = "Standard"
  account_replication_type        = local.is_prod ? "ZRS" : "LRS"
  is_hns_enabled                  = true
  min_tls_version                 = "TLS1_2"
  shared_access_key_enabled       = false # identity-based access only (Unity Catalog, Data Factory, Purview)
  default_to_oauth_authentication = true
  allow_nested_items_to_be_public = false
  public_network_access_enabled   = true # firewall below; data traffic uses private endpoints
  tags                            = local.tags

  network_rules {
    default_action = "Deny"
    bypass         = ["AzureServices"]

    # Unity Catalog reaches the lake through the Databricks access connectors.
    dynamic "private_link_access" {
      for_each = [azurerm_databricks_access_connector.catalog.id, azurerm_databricks_access_connector.workloads.id]
      content {
        endpoint_resource_id = private_link_access.value
      }
    }
  }

  blob_properties {
    delete_retention_policy {
      days = local.is_prod ? 30 : 7
    }
    container_delete_retention_policy {
      days = local.is_prod ? 30 : 7
    }
  }
}

resource "azurerm_storage_container" "lake" {
  # lake: bronze/silver/gold/control (Delta); landing: incoming files; catalog: Unity Catalog managed storage
  for_each              = toset(["lake", "landing", "catalog"])
  name                  = each.key
  storage_account_id    = azurerm_storage_account.lake.id
  container_access_type = "private"
}

# Bronze check results are kept for 2 years (contract section 8).
resource "azurerm_storage_management_policy" "lake" {
  storage_account_id = azurerm_storage_account.lake.id

  rule {
    name    = "bronze-check-results-2y"
    enabled = true
    filters {
      blob_types   = ["blockBlob"]
      prefix_match = ["lake/bronze/check_results/"]
    }
    actions {
      base_blob {
        tier_to_cool_after_days_since_modification_greater_than = 90
        delete_after_days_since_modification_greater_than       = 730
      }
    }
  }

  rule {
    name    = "landing-cleanup"
    enabled = true
    filters {
      blob_types   = ["blockBlob"]
      prefix_match = ["landing/processed/"]
    }
    actions {
      base_blob {
        delete_after_days_since_modification_greater_than = 30
      }
    }
  }
}

# ---------------------------------------------------------------- Databricks (VNet-injected, no public IP)
# Two access connectors:
#   catalog:   system-assigned identity -> Unity Catalog storage credential for the lake and catalog storage
#   workloads: the quality-engine and lakehouse user-assigned identities -> Unity Catalog service credentials,
#              so jobs get Entra tokens for the DataTrust API (Pipeline role) and Azure SQL as those identities.
resource "azurerm_databricks_access_connector" "catalog" {
  name                = "dbac-${local.name}-catalog"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["data"].name
  tags                = local.tags

  identity {
    type = "SystemAssigned"
  }
}

resource "azurerm_databricks_access_connector" "workloads" {
  name                = "dbac-${local.name}-workloads"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["data"].name
  tags                = local.tags

  identity {
    type = "UserAssigned"
    identity_ids = [
      azurerm_user_assigned_identity.workload["quality"].id,
      azurerm_user_assigned_identity.workload["lakehouse"].id,
    ]
  }
}

resource "azurerm_role_assignment" "lake_data" {
  # Storage Blob Data Contributor on the lake for Unity Catalog and the engine / lakehouse identities.
  for_each = {
    catalog   = azurerm_databricks_access_connector.catalog.identity[0].principal_id
    quality   = azurerm_user_assigned_identity.workload["quality"].principal_id
    lakehouse = azurerm_user_assigned_identity.workload["lakehouse"].principal_id
    adf       = azurerm_data_factory.main.identity[0].principal_id
  }
  scope                = azurerm_storage_account.lake.id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = each.value
  principal_type       = "ServicePrincipal"
}

resource "azurerm_databricks_workspace" "main" {
  name                                  = "dbw-${local.name}"
  location                              = var.location
  resource_group_name                   = azurerm_resource_group.rg["data"].name
  sku                                   = var.databricks_sku
  managed_resource_group_name           = "rg-${local.name}-dbw-managed"
  public_network_access_enabled         = true # workspace UI/API (GitHub-hosted runners deploy bundles); clusters have no public IPs
  network_security_group_rules_required = "AllRules"
  tags                                  = local.tags

  custom_parameters {
    no_public_ip                                         = true
    virtual_network_id                                   = azurerm_virtual_network.vnet["data"].id
    public_subnet_name                                   = azurerm_subnet.subnet["dbw_host"].name
    private_subnet_name                                  = azurerm_subnet.subnet["dbw_container"].name
    public_subnet_network_security_group_association_id  = azurerm_subnet_network_security_group_association.nsg["dbw_host"].id
    private_subnet_network_security_group_association_id = azurerm_subnet_network_security_group_association.nsg["dbw_container"].id
  }

  depends_on = [azurerm_subnet_nat_gateway_association.data]
}

# ---------------------------------------------------------------- Data Factory (managed VNet)
resource "azurerm_data_factory" "main" {
  name                            = "adf-${local.compact}"
  location                        = var.location
  resource_group_name             = azurerm_resource_group.rg["data"].name
  managed_virtual_network_enabled = true
  public_network_enabled          = true                                                           # authoring UI; data movement runs in the managed VNet
  purview_id                      = var.enable_purview ? azurerm_purview_account.main[0].id : null # pipeline lineage to Purview
  tags                            = local.tags

  identity {
    type = "SystemAssigned"
  }
}

resource "azurerm_data_factory_integration_runtime_azure" "managed_vnet" {
  name                    = "ir-managed-vnet"
  data_factory_id         = azurerm_data_factory.main.id
  location                = var.location
  virtual_network_enabled = true
  time_to_live_min        = 10
}

# Managed private endpoints are created "pending"; the infra workflow approves them on the storage account.
resource "azurerm_data_factory_managed_private_endpoint" "lake" {
  name               = "mpe-lake-dfs"
  data_factory_id    = azurerm_data_factory.main.id
  target_resource_id = azurerm_storage_account.lake.id
  subresource_name   = "dfs"
}

resource "azurerm_data_factory_linked_service_data_lake_storage_gen2" "lake" {
  name                     = "ls_lake"
  data_factory_id          = azurerm_data_factory.main.id
  url                      = azurerm_storage_account.lake.primary_dfs_endpoint
  use_managed_identity     = true
  integration_runtime_name = azurerm_data_factory_integration_runtime_azure.managed_vnet.name
}

resource "azurerm_data_factory_custom_dataset" "landing" {
  name            = "ds_landing_incoming"
  data_factory_id = azurerm_data_factory.main.id
  type            = "Binary"
  linked_service {
    name = azurerm_data_factory_linked_service_data_lake_storage_gen2.lake.name
  }
  type_properties_json = jsonencode({
    location = { type = "AzureBlobFSLocation", fileSystem = "landing", folderPath = "incoming" }
  })
}

resource "azurerm_data_factory_custom_dataset" "raw" {
  name            = "ds_lake_raw"
  data_factory_id = azurerm_data_factory.main.id
  type            = "Binary"
  linked_service {
    name = azurerm_data_factory_linked_service_data_lake_storage_gen2.lake.name
  }
  type_properties_json = jsonencode({
    location = { type = "AzureBlobFSLocation", fileSystem = "landing", folderPath = "processed" }
  })
}

# Placeholder source pipeline: moves files that source systems drop in landing/incoming to landing/processed,
# where the lakehouse and quality jobs pick them up. Real source pipelines (Snowflake, Azure SQL, on-premises via
# a self-hosted IR in snet-integration) are added per domain; each should trigger datatrust-quality-<env> after load.
resource "azurerm_data_factory_pipeline" "ingest_landing" {
  name            = "pl_ingest_landing"
  data_factory_id = azurerm_data_factory.main.id
  description     = "Moves landed source files into landing/processed for the DataTrust lakehouse and quality jobs."
  concurrency     = 1
  activities_json = jsonencode([{
    name    = "Copy_incoming"
    type    = "Copy"
    policy  = { timeout = "0.01:00:00", retry = 2, retryIntervalInSeconds = 60 }
    inputs  = [{ referenceName = azurerm_data_factory_custom_dataset.landing.name, type = "DatasetReference" }]
    outputs = [{ referenceName = azurerm_data_factory_custom_dataset.raw.name, type = "DatasetReference" }]
    typeProperties = {
      source = {
        type = "BinarySource"
        storeSettings = {
          type                       = "AzureBlobFSReadSettings"
          recursive                  = true
          wildcardFileName           = "*"
          deleteFilesAfterCompletion = true
        }
        formatSettings = { type = "BinaryReadSettings" }
      }
      sink = {
        type          = "BinarySink"
        storeSettings = { type = "AzureBlobFSWriteSettings", copyBehavior = "PreserveHierarchy" }
      }
    }
  }])
}

resource "azurerm_data_factory_trigger_schedule" "ingest_landing" {
  count           = var.adf_ingest_interval_minutes > 0 ? 1 : 0
  name            = "tr_ingest_landing"
  data_factory_id = azurerm_data_factory.main.id
  pipeline_name   = azurerm_data_factory_pipeline.ingest_landing.name
  frequency       = "Minute"
  interval        = var.adf_ingest_interval_minutes
  activated       = true
}
