# Hub-and-spoke network (design section 9, figure 3).
#   Hub:         Azure Firewall (enable_firewall), VPN Gateway (enable_vpn_gateway), Bastion (enable_bastion),
#                central Private DNS zones linked to every VNet.
#   App spoke:   internal Container Apps environment, API Management (internal), private endpoints for
#                Azure SQL, AI Search, Key Vault, Container Registry, Event Grid.
#   Data spoke:  VNet-injected Databricks (no public IP, NAT gateway outbound), integration subnet for a
#                self-hosted integration runtime (Purview / Data Factory scans of on-premises sources),
#                private endpoints for ADLS, Purview and Snowflake (Private Link, external).
# Without the firewall the spokes are also peered directly (dev). With it, spoke-to-spoke traffic and
# Container Apps outbound traffic go through the firewall (route tables in firewall.tf).

locals {
  vnets = {
    hub  = { cidr = var.address_space.hub }
    app  = { cidr = var.address_space.app_spoke }
    data = { cidr = var.address_space.data_spoke }
  }

  subnets = {
    firewall      = { vnet = "hub", name = "AzureFirewallSubnet", cidr = cidrsubnet(var.address_space.hub, 4, 0), delegation = null, enabled = var.enable_firewall }
    gateway       = { vnet = "hub", name = "GatewaySubnet", cidr = cidrsubnet(var.address_space.hub, 4, 1), delegation = null, enabled = var.enable_vpn_gateway }
    bastion       = { vnet = "hub", name = "AzureBastionSubnet", cidr = cidrsubnet(var.address_space.hub, 4, 2), delegation = null, enabled = var.enable_bastion }
    aca           = { vnet = "app", name = "snet-aca", cidr = cidrsubnet(var.address_space.app_spoke, 3, 0), delegation = "Microsoft.App/environments", enabled = true }
    app_pe        = { vnet = "app", name = "snet-pe", cidr = cidrsubnet(var.address_space.app_spoke, 4, 2), delegation = null, enabled = true }
    apim          = { vnet = "app", name = "snet-apim", cidr = cidrsubnet(var.address_space.app_spoke, 7, 24), delegation = null, enabled = true }
    dbw_host      = { vnet = "data", name = "snet-dbw-host", cidr = cidrsubnet(var.address_space.data_spoke, 4, 0), delegation = "Microsoft.Databricks/workspaces", enabled = true }
    dbw_container = { vnet = "data", name = "snet-dbw-container", cidr = cidrsubnet(var.address_space.data_spoke, 4, 1), delegation = "Microsoft.Databricks/workspaces", enabled = true }
    data_pe       = { vnet = "data", name = "snet-pe", cidr = cidrsubnet(var.address_space.data_spoke, 4, 2), delegation = null, enabled = true }
    integration   = { vnet = "data", name = "snet-integration", cidr = cidrsubnet(var.address_space.data_spoke, 4, 3), delegation = null, enabled = true }
  }

  # Subnets that get an NSG (Azure-managed subnets in the hub must not have one, or need special rules).
  nsg_subnets = ["aca", "app_pe", "apim", "dbw_host", "dbw_container", "data_pe", "integration"]

  private_dns_zones = {
    keyvault       = "privatelink.vaultcore.azure.net"
    acr            = "privatelink.azurecr.io"
    sql            = "privatelink.database.windows.net"
    search         = "privatelink.search.windows.net"
    blob           = "privatelink.blob.core.windows.net"
    dfs            = "privatelink.dfs.core.windows.net"
    queue          = "privatelink.queue.core.windows.net"
    eventgrid      = "privatelink.eventgrid.azure.net"
    purview        = "privatelink.purview.azure.com"
    purview_portal = "privatelink.purviewstudio.azure.com"
  }
}

resource "azurerm_virtual_network" "vnet" {
  for_each            = local.vnets
  name                = "vnet-${local.name}-${each.key}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  address_space       = [each.value.cidr]
  tags                = local.tags
}

resource "azurerm_subnet" "subnet" {
  for_each             = { for k, v in local.subnets : k => v if v.enabled }
  name                 = each.value.name
  resource_group_name  = azurerm_virtual_network.vnet[each.value.vnet].resource_group_name
  virtual_network_name = azurerm_virtual_network.vnet[each.value.vnet].name
  address_prefixes     = [each.value.cidr]

  # Hub subnets for Azure-managed services keep the platform default for outbound access.
  default_outbound_access_enabled   = each.value.vnet == "hub" ? true : false
  private_endpoint_network_policies = contains(["app_pe", "data_pe"], each.key) ? "Enabled" : "Disabled"

  dynamic "delegation" {
    for_each = each.value.delegation == null ? [] : [each.value.delegation]
    content {
      name = "delegation"
      service_delegation {
        name = delegation.value
      }
    }
  }
}

# ---------------------------------------------------------------- peering
locals {
  peerings = merge(
    {
      hub-app  = { from = "hub", to = "app" }
      app-hub  = { from = "app", to = "hub" }
      hub-data = { from = "hub", to = "data" }
      data-hub = { from = "data", to = "hub" }
    },
    # Direct spoke-to-spoke peering only when there is no firewall to route through.
    var.enable_firewall ? {} : {
      app-data = { from = "app", to = "data" }
      data-app = { from = "data", to = "app" }
    }
  )
}

resource "azurerm_virtual_network_peering" "peer" {
  for_each                     = local.peerings
  name                         = "peer-${each.key}"
  resource_group_name          = azurerm_virtual_network.vnet[each.value.from].resource_group_name
  virtual_network_name         = azurerm_virtual_network.vnet[each.value.from].name
  remote_virtual_network_id    = azurerm_virtual_network.vnet[each.value.to].id
  allow_virtual_network_access = true
  allow_forwarded_traffic      = true
  # Spokes reach on-premises through the hub VPN gateway.
  allow_gateway_transit = var.enable_vpn_gateway && each.value.from == "hub"
  use_remote_gateways   = var.enable_vpn_gateway && each.value.to == "hub"

  depends_on = [azurerm_virtual_network_gateway.vpn]
}

# ---------------------------------------------------------------- network security groups
resource "azurerm_network_security_group" "nsg" {
  for_each            = toset(local.nsg_subnets)
  name                = "nsg-${local.name}-${replace(each.key, "_", "-")}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  tags                = local.tags
}

# API Management (internal VNet mode) required rules.
resource "azurerm_network_security_rule" "apim" {
  for_each = {
    mgmt-in     = { priority = 100, direction = "Inbound", src = "ApiManagement", dst = "VirtualNetwork", port = "3443" }
    lb-in       = { priority = 110, direction = "Inbound", src = "AzureLoadBalancer", dst = "VirtualNetwork", port = "6390" }
    vnet-in     = { priority = 120, direction = "Inbound", src = "VirtualNetwork", dst = "VirtualNetwork", port = "443" }
    storage-out = { priority = 100, direction = "Outbound", src = "VirtualNetwork", dst = "Storage", port = "443" }
    sql-out     = { priority = 110, direction = "Outbound", src = "VirtualNetwork", dst = "Sql", port = "1433" }
    kv-out      = { priority = 120, direction = "Outbound", src = "VirtualNetwork", dst = "AzureKeyVault", port = "443" }
    monitor-out = { priority = 130, direction = "Outbound", src = "VirtualNetwork", dst = "AzureMonitor", port = "443" }
  }
  name                        = "allow-${each.key}"
  priority                    = each.value.priority
  direction                   = each.value.direction
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = each.value.port
  source_address_prefix       = each.value.src
  destination_address_prefix  = each.value.dst
  resource_group_name         = azurerm_resource_group.rg["network"].name
  network_security_group_name = azurerm_network_security_group.nsg["apim"].name
}

# The integration subnet (self-hosted IR) accepts nothing from outside the VNets.
resource "azurerm_network_security_rule" "integration_deny_internet" {
  name                        = "deny-internet-in"
  priority                    = 4000
  direction                   = "Inbound"
  access                      = "Deny"
  protocol                    = "*"
  source_port_range           = "*"
  destination_port_range      = "*"
  source_address_prefix       = "Internet"
  destination_address_prefix  = "*"
  resource_group_name         = azurerm_resource_group.rg["network"].name
  network_security_group_name = azurerm_network_security_group.nsg["integration"].name
}

resource "azurerm_subnet_network_security_group_association" "nsg" {
  for_each                  = azurerm_network_security_group.nsg
  subnet_id                 = azurerm_subnet.subnet[each.key].id
  network_security_group_id = each.value.id
}

# ---------------------------------------------------------------- outbound (NAT) for Databricks no-public-IP clusters
resource "azurerm_public_ip" "nat" {
  name                = "pip-${local.name}-nat"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  allocation_method   = "Static"
  sku                 = "Standard"
  tags                = local.tags
}

resource "azurerm_nat_gateway" "data" {
  name                = "ng-${local.name}-data"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  sku_name            = "Standard"
  tags                = local.tags
}

resource "azurerm_nat_gateway_public_ip_association" "data" {
  nat_gateway_id       = azurerm_nat_gateway.data.id
  public_ip_address_id = azurerm_public_ip.nat.id
}

resource "azurerm_subnet_nat_gateway_association" "data" {
  for_each       = toset(["dbw_host", "dbw_container", "integration"])
  subnet_id      = azurerm_subnet.subnet[each.key].id
  nat_gateway_id = azurerm_nat_gateway.data.id
}

# ---------------------------------------------------------------- private DNS (central, linked to every VNet)
resource "azurerm_private_dns_zone" "zone" {
  for_each            = local.private_dns_zones
  name                = each.value
  resource_group_name = azurerm_resource_group.rg["network"].name
  tags                = local.tags
}

resource "azurerm_private_dns_zone_virtual_network_link" "link" {
  for_each = { for pair in setproduct(keys(local.private_dns_zones), keys(local.vnets)) : "${pair[0]}-${pair[1]}" => {
    zone = pair[0]
    vnet = pair[1]
  } }
  name                  = "link-${each.value.vnet}"
  resource_group_name   = azurerm_resource_group.rg["network"].name
  private_dns_zone_name = azurerm_private_dns_zone.zone[each.value.zone].name
  virtual_network_id    = azurerm_virtual_network.vnet[each.value.vnet].id
  registration_enabled  = false
  tags                  = local.tags
}

# ---------------------------------------------------------------- Bastion (optional)
resource "azurerm_public_ip" "bastion" {
  count               = var.enable_bastion ? 1 : 0
  name                = "pip-${local.name}-bastion"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  allocation_method   = "Static"
  sku                 = "Standard"
  tags                = local.tags
}

resource "azurerm_bastion_host" "hub" {
  count               = var.enable_bastion ? 1 : 0
  name                = "bas-${local.name}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  sku                 = "Standard"
  tunneling_enabled   = true
  tags                = local.tags

  ip_configuration {
    name                 = "ipconfig"
    subnet_id            = azurerm_subnet.subnet["bastion"].id
    public_ip_address_id = azurerm_public_ip.bastion[0].id
  }
}

# ---------------------------------------------------------------- VPN gateway (optional, on-premises sources)
resource "azurerm_public_ip" "vpn" {
  count               = var.enable_vpn_gateway ? 1 : 0
  name                = "pip-${local.name}-vpn"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  allocation_method   = "Static"
  sku                 = "Standard"
  zones               = ["1", "2", "3"]
  tags                = local.tags
}

resource "azurerm_virtual_network_gateway" "vpn" {
  count               = var.enable_vpn_gateway ? 1 : 0
  name                = "vgw-${local.name}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  type                = "Vpn"
  vpn_type            = "RouteBased"
  sku                 = var.vpn_gateway_sku
  generation          = "Generation1"
  active_active       = false
  bgp_enabled         = false
  tags                = local.tags

  ip_configuration {
    name                          = "vnetGatewayConfig"
    public_ip_address_id          = azurerm_public_ip.vpn[0].id
    private_ip_address_allocation = "Dynamic"
    subnet_id                     = azurerm_subnet.subnet["gateway"].id
  }
}

resource "azurerm_local_network_gateway" "onprem" {
  count               = var.enable_vpn_gateway && var.onprem_vpn != null ? 1 : 0
  name                = "lgw-${local.name}-onprem"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  gateway_address     = var.onprem_vpn.gateway_ip
  address_space       = var.onprem_vpn.address_space
  tags                = local.tags
}

resource "azurerm_virtual_network_gateway_connection" "onprem" {
  count                      = var.enable_vpn_gateway && var.onprem_vpn != null ? 1 : 0
  name                       = "cn-${local.name}-onprem"
  location                   = var.location
  resource_group_name        = azurerm_resource_group.rg["network"].name
  type                       = "IPsec"
  virtual_network_gateway_id = azurerm_virtual_network_gateway.vpn[0].id
  local_network_gateway_id   = azurerm_local_network_gateway.onprem[0].id
  shared_key                 = var.vpn_shared_key
  tags                       = local.tags

  lifecycle {
    precondition {
      condition     = var.vpn_shared_key != null
      error_message = "Set vpn_shared_key (GitHub secret VPN_SHARED_KEY) when onprem_vpn is configured."
    }
  }
}
