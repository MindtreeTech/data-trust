# Edge: Front Door Premium + WAF (public entry, HTTPS), API Management (internal: auth + throttling).
# Request path: browser -> Front Door + WAF -> (Private Link) -> datatrust-web (nginx) -> APIM (internal, validate-jwt,
# rate limit) -> datatrust-backend (internal ingress) -> Azure SQL / AI Search / Purview / Event Grid.

# ---------------------------------------------------------------- API Management (internal VNet mode)
resource "azurerm_public_ip" "apim" {
  # stv2 internal APIM still needs a Standard public IP for its management plane.
  count               = var.enable_apim ? 1 : 0
  name                = "pip-${local.name}-apim"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg["network"].name
  allocation_method   = "Static"
  sku                 = "Standard"
  domain_name_label   = "apim-${local.compact}"
  tags                = local.tags
}

resource "azurerm_api_management" "main" {
  count                = var.enable_apim ? 1 : 0
  name                 = "apim-${local.compact}"
  location             = var.location
  resource_group_name  = azurerm_resource_group.rg["app"].name
  publisher_name       = "DataTrust platform team"
  publisher_email      = var.apim_publisher_email
  sku_name             = var.apim_sku
  virtual_network_type = "Internal"
  public_ip_address_id = azurerm_public_ip.apim[0].id
  tags                 = local.tags

  virtual_network_configuration {
    subnet_id = azurerm_subnet.subnet["apim"].id
  }

  identity {
    type = "SystemAssigned"
  }

  security {
    frontend_tls10_enabled = false
    frontend_tls11_enabled = false
    backend_tls10_enabled  = false
    backend_tls11_enabled  = false
  }

  depends_on = [azurerm_subnet_network_security_group_association.nsg, azurerm_subnet_route_table_association.spoke]
}

# Internal APIM needs private DNS for its gateway host name.
resource "azurerm_private_dns_zone" "apim" {
  count               = var.enable_apim ? 1 : 0
  name                = "azure-api.net"
  resource_group_name = azurerm_resource_group.rg["network"].name
  tags                = local.tags
}

resource "azurerm_private_dns_a_record" "apim" {
  count               = var.enable_apim ? 1 : 0
  name                = azurerm_api_management.main[0].name
  zone_name           = azurerm_private_dns_zone.apim[0].name
  resource_group_name = azurerm_resource_group.rg["network"].name
  ttl                 = 300
  records             = azurerm_api_management.main[0].private_ip_addresses
}

resource "azurerm_private_dns_zone_virtual_network_link" "apim" {
  for_each              = var.enable_apim ? azurerm_virtual_network.vnet : {}
  name                  = "link-${each.key}"
  resource_group_name   = azurerm_resource_group.rg["network"].name
  private_dns_zone_name = azurerm_private_dns_zone.apim[0].name
  virtual_network_id    = each.value.id
}

resource "azurerm_api_management_logger" "appinsights" {
  count               = var.enable_apim ? 1 : 0
  name                = "appinsights"
  api_management_name = azurerm_api_management.main[0].name
  resource_group_name = azurerm_resource_group.rg["app"].name
  resource_id         = azurerm_application_insights.main.id

  application_insights {
    connection_string = azurerm_application_insights.main.connection_string
  }
}

resource "azurerm_api_management_api" "datatrust" {
  count                 = var.enable_apim ? 1 : 0
  name                  = "datatrust"
  display_name          = "DataTrust API"
  resource_group_name   = azurerm_resource_group.rg["app"].name
  api_management_name   = azurerm_api_management.main[0].name
  revision              = "1"
  path                  = "api"
  protocols             = ["https"]
  service_url           = "https://${azurerm_container_app.backend.ingress[0].fqdn}/api"
  subscription_required = false # callers authenticate with Entra ID bearer tokens (validate-jwt below)
}

resource "azurerm_api_management_api_operation" "all" {
  for_each            = var.enable_apim ? toset(["GET", "POST", "PUT", "PATCH", "DELETE"]) : toset([])
  operation_id        = "all-${lower(each.key)}"
  api_name            = azurerm_api_management_api.datatrust[0].name
  api_management_name = azurerm_api_management.main[0].name
  resource_group_name = azurerm_resource_group.rg["app"].name
  display_name        = "${each.key} /*"
  method              = each.key
  url_template        = "/*"
}

locals {
  # v1 tokens (requested_access_token_version = 1): aud = identifier URI, iss = sts.windows.net.
  # v2 issuer and the API client ID are accepted too, so either token version passes.
  apim_audiences = compact([
    local.entra.api_audience,
    try(azuread_application.api[0].client_id, ""),
  ])
}

resource "azurerm_api_management_api_policy" "datatrust" {
  count               = var.enable_apim ? 1 : 0
  api_name            = azurerm_api_management_api.datatrust[0].name
  api_management_name = azurerm_api_management.main[0].name
  resource_group_name = azurerm_resource_group.rg["app"].name
  xml_content         = <<-XML
    <policies>
      <inbound>
        <base />
        <validate-jwt header-name="Authorization" require-scheme="Bearer" failed-validation-httpcode="401"
            failed-validation-error-message="Missing or invalid Entra ID token" output-token-variable-name="jwt">
          <openid-config url="https://login.microsoftonline.com/${local.entra.tenant_id}/v2.0/.well-known/openid-configuration" />
          <audiences>
            ${join("\n        ", [for a in local.apim_audiences : "<audience>${a}</audience>"])}
          </audiences>
          <issuers>
            <issuer>https://sts.windows.net/${local.entra.tenant_id}/</issuer>
            <issuer>https://login.microsoftonline.com/${local.entra.tenant_id}/v2.0</issuer>
          </issuers>
        </validate-jwt>
        <rate-limit-by-key calls="${var.apim_rate_limit_per_minute}" renewal-period="60"
            counter-key="@(((Jwt)context.Variables["jwt"]).Subject ?? context.Request.IpAddress)" />
        <set-header name="X-Forwarded-Host" exists-action="skip">
          <value>@(context.Request.OriginalUrl.Host)</value>
        </set-header>
      </inbound>
      <backend>
        <forward-request timeout="60" />
      </backend>
      <outbound>
        <base />
        <set-header name="X-Powered-By" exists-action="delete" />
      </outbound>
      <on-error>
        <base />
      </on-error>
    </policies>
  XML
}

resource "azurerm_api_management_diagnostic" "appinsights" {
  count                    = var.enable_apim ? 1 : 0
  identifier               = "applicationinsights"
  api_management_name      = azurerm_api_management.main[0].name
  resource_group_name      = azurerm_resource_group.rg["app"].name
  api_management_logger_id = azurerm_api_management_logger.appinsights[0].id
  sampling_percentage      = 100
  always_log_errors        = true
  verbosity                = "information"
}

# ---------------------------------------------------------------- Front Door Premium + WAF
resource "azurerm_cdn_frontdoor_profile" "main" {
  count                    = var.enable_front_door ? 1 : 0
  name                     = "afd-${local.name}"
  resource_group_name      = azurerm_resource_group.rg["app"].name
  sku_name                 = "Premium_AzureFrontDoor" # Private Link origins and managed WAF rules need Premium
  response_timeout_seconds = 60
  tags                     = local.tags
}

resource "azurerm_cdn_frontdoor_endpoint" "main" {
  count                    = var.enable_front_door ? 1 : 0
  name                     = "datatrust-${local.compact}"
  cdn_frontdoor_profile_id = azurerm_cdn_frontdoor_profile.main[0].id
  tags                     = local.tags
}

resource "azurerm_cdn_frontdoor_origin_group" "web" {
  count                    = var.enable_front_door ? 1 : 0
  name                     = "og-web"
  cdn_frontdoor_profile_id = azurerm_cdn_frontdoor_profile.main[0].id
  session_affinity_enabled = false

  load_balancing {
    sample_size                 = 4
    successful_samples_required = 3
  }

  health_probe {
    protocol            = "Https"
    path                = "/"
    request_type        = "HEAD"
    interval_in_seconds = 60
  }
}

# Private Link to the internal Container Apps environment. The connection is created "pending";
# the infra workflow approves it (scripts/approve-private-endpoints.sh).
resource "azurerm_cdn_frontdoor_origin" "web" {
  count                          = var.enable_front_door ? 1 : 0
  name                           = "origin-web"
  cdn_frontdoor_origin_group_id  = azurerm_cdn_frontdoor_origin_group.web[0].id
  enabled                        = true
  host_name                      = azurerm_container_app.web.ingress[0].fqdn
  origin_host_header             = azurerm_container_app.web.ingress[0].fqdn
  certificate_name_check_enabled = true
  http_port                      = 80
  https_port                     = 443
  priority                       = 1
  weight                         = 1000

  private_link {
    location               = var.location
    private_link_target_id = azurerm_container_app_environment.main.id
    target_type            = "managedEnvironments"
    request_message        = "DataTrust Front Door"
  }
}

resource "azurerm_cdn_frontdoor_route" "web" {
  count                         = var.enable_front_door ? 1 : 0
  name                          = "route-web"
  cdn_frontdoor_endpoint_id     = azurerm_cdn_frontdoor_endpoint.main[0].id
  cdn_frontdoor_origin_group_id = azurerm_cdn_frontdoor_origin_group.web[0].id
  cdn_frontdoor_origin_ids      = [azurerm_cdn_frontdoor_origin.web[0].id]
  patterns_to_match             = ["/*"]
  supported_protocols           = ["Http", "Https"]
  https_redirect_enabled        = true
  forwarding_protocol           = "HttpsOnly"
  link_to_default_domain        = true
}

resource "azurerm_cdn_frontdoor_firewall_policy" "main" {
  count                             = var.enable_front_door ? 1 : 0
  name                              = "waf${local.compact}"
  resource_group_name               = azurerm_resource_group.rg["app"].name
  sku_name                          = "Premium_AzureFrontDoor"
  mode                              = "Prevention"
  enabled                           = true
  request_body_check_enabled        = true
  custom_block_response_status_code = 403
  tags                              = local.tags

  managed_rule {
    type    = "Microsoft_DefaultRuleSet"
    version = "2.1"
    action  = "Block"
  }

  managed_rule {
    type    = "Microsoft_BotManagerRuleSet"
    version = "1.1"
    action  = "Block"
  }

  custom_rule {
    name                           = "RateLimitPerIp"
    enabled                        = true
    priority                       = 100
    type                           = "RateLimitRule"
    action                         = "Block"
    rate_limit_duration_in_minutes = 1
    rate_limit_threshold           = 1000

    match_condition {
      match_variable = "RemoteAddr"
      operator       = "IPMatch"
      match_values   = ["0.0.0.0/0", "::/0"]
    }
  }
}

resource "azurerm_cdn_frontdoor_security_policy" "main" {
  count                    = var.enable_front_door ? 1 : 0
  name                     = "secpol-waf"
  cdn_frontdoor_profile_id = azurerm_cdn_frontdoor_profile.main[0].id

  security_policies {
    firewall {
      cdn_frontdoor_firewall_policy_id = azurerm_cdn_frontdoor_firewall_policy.main[0].id
      association {
        patterns_to_match = ["/*"]
        domain {
          cdn_frontdoor_domain_id = azurerm_cdn_frontdoor_endpoint.main[0].id
        }
      }
    }
  }
}
