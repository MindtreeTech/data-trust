# Azure Firewall in the hub (enable_firewall; off in dev for cost, on in prod).
# When on:
#   - the spokes are no longer peered directly; app <-> data traffic (Databricks quality engine -> APIM,
#     Container Apps -> data private endpoints) is routed through the firewall and allowed by network rules;
#   - Container Apps outbound traffic (0.0.0.0/0) goes through the firewall: only the FQDNs below are allowed
#     (Entra ID, Azure Monitor, container registries, ServiceNow/Teams, plus firewall_allowed_fqdns);
#   - Databricks clusters keep the NAT gateway for the control plane (Databricks needs many endpoints;
#     route them through the firewall later with the published Databricks FQDN/IP list if required).
# The firewall is billed per hour while it exists; infra/scripts/env-power.sh can deallocate it.

locals {
  firewall_private_ip = var.enable_firewall ? azurerm_firewall.hub[0].ip_configuration[0].private_ip_address : null

  # subnet key -> routes (prefix name -> address prefix) sent to the firewall
  firewall_routes = var.enable_firewall ? {
    aca           = { default = "0.0.0.0/0", data-spoke = var.address_space.data_spoke }
    app_pe        = { data-spoke = var.address_space.data_spoke }
    apim          = { data-spoke = var.address_space.data_spoke }
    dbw_host      = { app-spoke = var.address_space.app_spoke }
    dbw_container = { app-spoke = var.address_space.app_spoke }
    data_pe       = { app-spoke = var.address_space.app_spoke }
    integration   = { app-spoke = var.address_space.app_spoke }
  } : {}

  firewall_app_fqdns = distinct(concat([
    "mcr.microsoft.com", "*.data.mcr.microsoft.com", "*.azurecr.io",
    "login.microsoftonline.com", "*.login.microsoft.com", "login.microsoft.com", "graph.microsoft.com",
    "management.azure.com", "*.identity.azure.net",
    "*.monitor.azure.com", "*.in.applicationinsights.azure.com", "*.applicationinsights.azure.com",
    "*.service-now.com", "*.webhook.office.com", "*.logic.azure.com", "*.environment.api.powerplatform.com",
    "*.purview.azure.com", "*.purview-service.microsoft.com",
  ], var.firewall_allowed_fqdns))
}

resource "azurerm_public_ip" "firewall" {
  count               = var.enable_firewall ? 1 : 0
  name                = "pip-${local.name}-afw"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  allocation_method   = "Static"
  sku                 = "Standard"
  zones               = local.is_prod ? ["1", "2", "3"] : null
  tags                = local.tags
}

resource "azurerm_firewall_policy" "hub" {
  count                    = var.enable_firewall ? 1 : 0
  name                     = "afwp-${local.name}"
  location                 = var.location
  resource_group_name      = azurerm_resource_group.rg["network"].name
  sku                      = var.firewall_sku_tier
  threat_intelligence_mode = "Deny"
  tags                     = local.tags

  dns {
    proxy_enabled = true
  }
}

resource "azurerm_firewall_policy_rule_collection_group" "datatrust" {
  count              = var.enable_firewall ? 1 : 0
  name               = "datatrust"
  firewall_policy_id = azurerm_firewall_policy.hub[0].id
  priority           = 200

  network_rule_collection {
    name     = "spoke-to-spoke"
    priority = 100
    action   = "Allow"

    rule {
      name                  = "data-to-app-https"
      protocols             = ["TCP"]
      source_addresses      = [var.address_space.data_spoke]
      destination_addresses = [var.address_space.app_spoke]
      destination_ports     = ["443"]
    }
    rule {
      name                  = "app-to-data-private-endpoints"
      protocols             = ["TCP"]
      source_addresses      = [var.address_space.app_spoke]
      destination_addresses = [var.address_space.data_spoke]
      destination_ports     = ["443", "1433"]
    }
  }

  network_rule_collection {
    name     = "azure-platform"
    priority = 200
    action   = "Allow"

    rule {
      name                  = "entra-and-monitor"
      protocols             = ["TCP"]
      source_addresses      = [var.address_space.app_spoke]
      destination_addresses = ["AzureActiveDirectory", "AzureMonitor"]
      destination_ports     = ["443"]
    }
  }

  application_rule_collection {
    name     = "container-apps-outbound"
    priority = 300
    action   = "Allow"

    rule {
      name              = "allowed-fqdns"
      source_addresses  = [var.address_space.app_spoke]
      destination_fqdns = local.firewall_app_fqdns
      protocols {
        type = "Https"
        port = 443
      }
    }
  }
}

resource "azurerm_firewall" "hub" {
  count               = var.enable_firewall ? 1 : 0
  name                = "afw-${local.name}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  sku_name            = "AZFW_VNet"
  sku_tier            = var.firewall_sku_tier
  firewall_policy_id  = azurerm_firewall_policy.hub[0].id
  zones               = local.is_prod ? ["1", "2", "3"] : null
  tags                = local.tags

  ip_configuration {
    name                 = "ipconfig"
    subnet_id            = azurerm_subnet.subnet["firewall"].id
    public_ip_address_id = azurerm_public_ip.firewall[0].id
  }

  depends_on = [azurerm_firewall_policy_rule_collection_group.datatrust]
}

resource "azurerm_route_table" "spoke" {
  for_each                      = local.firewall_routes
  name                          = "rt-${local.name}-${replace(each.key, "_", "-")}"
  location                      = var.location
  resource_group_name           = azurerm_resource_group.rg["network"].name
  bgp_route_propagation_enabled = each.key != "aca" # 0.0.0.0/0 must not be overridden by on-premises routes
  tags                          = local.tags

  dynamic "route" {
    for_each = each.value
    content {
      name                   = "to-firewall-${route.key}"
      address_prefix         = route.value
      next_hop_type          = "VirtualAppliance"
      next_hop_in_ip_address = local.firewall_private_ip
    }
  }
}

resource "azurerm_subnet_route_table_association" "spoke" {
  for_each       = azurerm_route_table.spoke
  subnet_id      = azurerm_subnet.subnet[each.key].id
  route_table_id = each.value.id
}
