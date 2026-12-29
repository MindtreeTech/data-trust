# Container Apps (design: "Container Apps: Java 25, Spring Boot"): internal environment with workload profiles in the
# application spoke, apps datatrust-backend (Spring Boot modular monolith) and datatrust-web (Angular on nginx).
# The quality engine and lakehouse run on Databricks (Asset Bundle), not here.
# Images start as a placeholder; .github/workflows/deploy-apps.yml sets the real images on every release.

resource "azurerm_container_app_environment" "main" {
  name                               = "cae-${local.name}"
  location                           = var.location
  resource_group_name                = azurerm_resource_group.rg["app"].name
  log_analytics_workspace_id         = azurerm_log_analytics_workspace.main.id
  infrastructure_subnet_id           = azurerm_subnet.subnet["aca"].id
  infrastructure_resource_group_name = "rg-${local.name}-aca-managed"
  internal_load_balancer_enabled     = true
  public_network_access              = "Disabled" # reached only through Front Door Private Link and the VNets
  zone_redundancy_enabled            = local.is_prod
  tags                               = local.tags

  workload_profile {
    name                  = "Consumption"
    workload_profile_type = "Consumption"
  }

  # Route tables on the subnet must exist first when the firewall is on (outbound goes through it).
  depends_on = [azurerm_subnet_route_table_association.spoke]
}

# Private DNS for the internal environment domain (APIM, Databricks and peered VNets resolve app FQDNs).
resource "azurerm_private_dns_zone" "aca" {
  name                = azurerm_container_app_environment.main.default_domain
  resource_group_name = azurerm_resource_group.rg["network"].name
  tags                = local.tags
}

resource "azurerm_private_dns_a_record" "aca" {
  for_each            = toset(["*", "@"])
  name                = each.key
  zone_name           = azurerm_private_dns_zone.aca.name
  resource_group_name = azurerm_resource_group.rg["network"].name
  ttl                 = 300
  records             = [azurerm_container_app_environment.main.static_ip_address]
}

resource "azurerm_private_dns_zone_virtual_network_link" "aca" {
  for_each              = azurerm_virtual_network.vnet
  name                  = "link-${each.key}"
  resource_group_name   = azurerm_resource_group.rg["network"].name
  private_dns_zone_name = azurerm_private_dns_zone.aca.name
  virtual_network_id    = each.value.id
}

locals {
  entra = var.create_app_registrations ? {
    tenant_id     = data.azurerm_client_config.current.tenant_id
    api_audience  = one(azuread_application.api[0].identifier_uris)
    spa_client_id = azuread_application.spa[0].client_id
    } : {
    tenant_id     = data.azurerm_client_config.current.tenant_id
    api_audience  = try(var.existing_app_registrations.api_audience, "")
    spa_client_id = try(var.existing_app_registrations.spa_client_id, "")
  }

  backend_app_name = "datatrust-backend"
  web_app_name     = "datatrust-web"

  # Built from the environment domain / Front Door endpoint (not the app resources) to avoid a dependency cycle
  # web -> backend -> app registration -> portal URL -> web.
  portal_url = var.enable_front_door ? "https://${azurerm_cdn_frontdoor_endpoint.main[0].host_name}" : "https://${local.web_app_name}.${azurerm_container_app_environment.main.default_domain}"

  # nginx in datatrust-web proxies /api/ to BACKEND_URL (contract section 9). Through APIM when it is enabled
  # (validate-jwt + rate limit), else straight to the backend's internal ingress.
  backend_url = var.enable_apim ? azurerm_api_management.main[0].gateway_url : "https://${azurerm_container_app.backend.ingress[0].fqdn}"

  catalog_source = local.purview_endpoint != "" ? "purview" : "seed"

  backend_env = {
    # contract section 3 / 9
    DT_DB_HOST                            = azurerm_mssql_server.main.fully_qualified_domain_name
    DT_DB_PORT                            = "1433"
    DT_DB_NAME                            = azurerm_mssql_database.main.name
    DT_DB_AUTH                            = "msi" # JDBC authentication=ActiveDirectoryManagedIdentity, msiClientId=${AZURE_CLIENT_ID}
    AZURE_CLIENT_ID                       = azurerm_user_assigned_identity.workload["backend"].client_id
    AUTH_MODE                             = "entra"
    ENTRA_TENANT_ID                       = local.entra.tenant_id
    ENTRA_API_AUDIENCE                    = local.entra.api_audience
    ENTRA_CLIENT_ID                       = local.entra.spa_client_id
    CATALOG_SOURCE                        = local.catalog_source
    PURVIEW_ENDPOINT                      = local.purview_endpoint
    SEARCH_MODE                           = "azure"
    SEARCH_ENDPOINT                       = "https://${azurerm_search_service.main.name}.search.windows.net"
    SEARCH_INDEX                          = var.search_index_name
    EVENTS_MODE                           = "eventgrid"
    EVENTGRID_ENDPOINT                    = azurerm_eventgrid_topic.quality.endpoint
    INTEGRATION_MODE                      = var.integration_mode
    SERVICENOW_URL                        = var.servicenow_url
    BUSINESS_TZ                           = var.business_timezone
    APPLICATIONINSIGHTS_CONNECTION_STRING = azurerm_application_insights.main.connection_string
    OTEL_SERVICE_NAME                     = local.backend_app_name
  }

  # Key Vault references: container app secret name -> environment variable
  backend_kv_env = {
    "servicenow-user"     = "SERVICENOW_USER"
    "servicenow-password" = "SERVICENOW_PASSWORD"
    "teams-webhook-url"   = "TEAMS_WEBHOOK_URL"
  }
}

# ---------------------------------------------------------------- backend (Java 25, Spring Boot)
resource "azurerm_container_app" "backend" {
  name                         = local.backend_app_name
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = azurerm_resource_group.rg["app"].name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = local.tags

  identity {
    type         = "UserAssigned"
    identity_ids = [azurerm_user_assigned_identity.workload["backend"].id]
  }

  registry {
    server   = azurerm_container_registry.main.login_server
    identity = azurerm_user_assigned_identity.workload["backend"].id
  }

  dynamic "secret" {
    for_each = local.backend_kv_env
    content {
      name                = secret.key
      identity            = azurerm_user_assigned_identity.workload["backend"].id
      key_vault_secret_id = azurerm_key_vault_secret.placeholder[secret.key].versionless_id
    }
  }

  ingress {
    external_enabled = true # VNet-visible (the environment itself is internal); APIM is the caller
    target_port      = 8080
    transport        = "auto"
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = var.backend_scale.min
    max_replicas = var.backend_scale.max

    container {
      name   = "backend"
      image  = local.images.backend
      cpu    = 1
      memory = "2Gi"

      dynamic "env" {
        for_each = local.backend_env
        content {
          name  = env.key
          value = env.value
        }
      }
      dynamic "env" {
        for_each = local.backend_kv_env
        content {
          name        = env.value
          secret_name = env.key
        }
      }

      startup_probe {
        transport               = "HTTP"
        port                    = 8080
        path                    = "/actuator/health/liveness"
        initial_delay           = 10
        interval_seconds        = 10
        failure_count_threshold = 18 # Flyway migrations on first start
      }
      liveness_probe {
        transport = "HTTP"
        port      = 8080
        path      = "/actuator/health/liveness"
      }
      readiness_probe {
        transport = "HTTP"
        port      = 8080
        path      = "/actuator/health/readiness"
      }
    }
  }

  lifecycle {
    ignore_changes = [template[0].container[0].image]
  }

  depends_on = [
    azurerm_role_assignment.kv_backend, azurerm_role_assignment.acr_pull, azurerm_private_endpoint.pe,
  ]
}

# ---------------------------------------------------------------- web (Angular on nginx)
resource "azurerm_container_app" "web" {
  name                         = local.web_app_name
  container_app_environment_id = azurerm_container_app_environment.main.id
  resource_group_name          = azurerm_resource_group.rg["app"].name
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  tags                         = local.tags

  identity {
    type         = "UserAssigned"
    identity_ids = [azurerm_user_assigned_identity.workload["web"].id]
  }

  registry {
    server   = azurerm_container_registry.main.login_server
    identity = azurerm_user_assigned_identity.workload["web"].id
  }

  ingress {
    external_enabled = true # Front Door Private Link origin
    target_port      = 80
    transport        = "auto"
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  template {
    min_replicas = 1
    max_replicas = local.is_prod ? 3 : 1

    container {
      name   = "web"
      image  = local.images.web
      cpu    = 0.25
      memory = "0.5Gi"

      dynamic "env" {
        for_each = {
          AUTH_MODE       = "entra"
          ENTRA_CLIENT_ID = local.entra.spa_client_id
          ENTRA_TENANT_ID = local.entra.tenant_id
          API_SCOPE       = "${local.entra.api_audience}/access_as_user"
          API_BASE        = "/api"
          BACKEND_URL     = local.backend_url
        }
        content {
          name  = env.key
          value = env.value
        }
      }

      liveness_probe {
        transport = "HTTP"
        port      = 80
        path      = "/"
      }
    }
  }

  lifecycle {
    ignore_changes = [template[0].container[0].image]
  }

  depends_on = [azurerm_role_assignment.acr_pull]
}
