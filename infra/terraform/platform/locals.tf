resource "random_string" "suffix" {
  # Globally unique names (storage, Key Vault, registry, Search, Front Door) get a stable random suffix.
  length  = 4
  lower   = true
  upper   = false
  numeric = true
  special = false
}

locals {
  name    = "${var.prefix}-${var.environment}" # e.g. dt-dev
  compact = "${var.prefix}${var.environment}${random_string.suffix.result}"
  is_prod = var.environment == "prod"

  tags = merge({
    workload    = "datatrust"
    environment = var.environment
    managed_by  = "terraform"
    repository  = "datatrust"
  }, var.tags)

  default_image = "mcr.microsoft.com/k8se/quickstart:latest"
  images = merge({
    backend = local.default_image
    web     = local.default_image
  }, var.container_images)

  sql_entra_admin = coalesce(var.sql_entra_admin, {
    login_username = "datatrust-deployer"
    object_id      = data.azurerm_client_config.current.object_id
  })

  purview_endpoint = var.enable_purview ? "https://${azurerm_purview_account.main[0].name}.purview.azure.com" : var.existing_purview_endpoint
  lake_root        = "abfss://${azurerm_storage_container.lake["lake"].name}@${azurerm_storage_account.lake.name}.dfs.core.windows.net"
}

resource "azurerm_resource_group" "rg" {
  for_each = toset(["network", "shared", "data", "app"])
  name     = "rg-${local.name}-${each.key}"
  location = var.location
  tags     = local.tags
}

resource "azurerm_consumption_budget_resource_group" "rg" {
  for_each          = var.monthly_budget > 0 ? azurerm_resource_group.rg : {}
  name              = "budget-${each.value.name}"
  resource_group_id = each.value.id
  amount            = var.monthly_budget
  time_grain        = "Monthly"

  time_period {
    start_date = "2026-12-01T00:00:00Z"
  }

  notification {
    enabled        = true
    operator       = "GreaterThan"
    threshold      = 80
    threshold_type = "Forecasted"
    contact_emails = var.budget_contact_emails
  }

  notification {
    enabled        = true
    operator       = "GreaterThan"
    threshold      = 100
    contact_emails = var.budget_contact_emails
  }

  lifecycle {
    ignore_changes = [time_period]
  }
}
