# Microsoft Entra ID app registrations (contract section 4): the API (scope access_as_user + DataTrust app roles)
# and the portal (SPA, MSAL). Assign users / groups to the roles in Enterprise applications -> "DataTrust API (<env>)".
# The quality-engine and lakehouse managed identities get the Pipeline application role.

locals {
  user_roles = {
    DataConsumer   = "Searches the catalogue and views quality."
    DataOwner      = "Owns datasets in a domain; approves access and schema changes."
    DataSteward    = "Curates metadata, certifies datasets, manages quality rules."
    DataEngineer   = "Maintains pipelines and fixes data issues."
    DataOfficeLead = "Oversees domain scorecards and certification."
    Admin          = "Administers DataTrust."
  }
}

resource "random_uuid" "api_scope" {}

resource "random_uuid" "role" {
  for_each = merge(local.user_roles, { Pipeline = "" })
}

resource "azuread_application" "api" {
  count            = var.create_app_registrations ? 1 : 0
  display_name     = "DataTrust API (${var.environment})"
  identifier_uris  = ["api://datatrust-${var.environment}-${random_string.suffix.result}"]
  sign_in_audience = "AzureADMyOrg"
  owners           = [data.azurerm_client_config.current.object_id]

  api {
    # v1 access tokens: the audience is the identifier URI, which the backend checks (ENTRA_API_AUDIENCE).
    requested_access_token_version = 1

    oauth2_permission_scope {
      id                         = random_uuid.api_scope.result
      value                      = "access_as_user"
      type                       = "User"
      enabled                    = true
      admin_consent_display_name = "Access DataTrust"
      admin_consent_description  = "Allows the DataTrust portal to call the DataTrust API as the signed-in user."
      user_consent_display_name  = "Access DataTrust"
      user_consent_description   = "Allows DataTrust to read the data catalogue and quality results on your behalf."
    }
  }

  dynamic "app_role" {
    for_each = local.user_roles
    content {
      id                   = random_uuid.role[app_role.key].result
      value                = app_role.key
      display_name         = app_role.key
      description          = app_role.value
      allowed_member_types = ["User"]
      enabled              = true
    }
  }

  app_role {
    id                   = random_uuid.role["Pipeline"].result
    value                = "Pipeline"
    display_name         = "Pipeline"
    description          = "Quality engine and lakehouse jobs: sync rules and post check runs."
    allowed_member_types = ["Application"]
    enabled              = true
  }
}

resource "azuread_application" "spa" {
  count            = var.create_app_registrations ? 1 : 0
  display_name     = "DataTrust Portal (${var.environment})"
  sign_in_audience = "AzureADMyOrg"
  owners           = [data.azurerm_client_config.current.object_id]

  single_page_application {
    redirect_uris = distinct(concat(
      ["${local.portal_url}/"],
      var.environment == "dev" ? ["http://localhost:4200/"] : [],
    ))
  }

  required_resource_access {
    resource_app_id = azuread_application.api[0].client_id
    resource_access {
      id   = random_uuid.api_scope.result
      type = "Scope"
    }
  }
}

resource "azuread_service_principal" "api" {
  count                        = var.create_app_registrations ? 1 : 0
  client_id                    = azuread_application.api[0].client_id
  owners                       = [data.azurerm_client_config.current.object_id]
  app_role_assignment_required = true # only users/groups assigned a DataTrust role can sign in
}

resource "azuread_service_principal" "spa" {
  count     = var.create_app_registrations ? 1 : 0
  client_id = azuread_application.spa[0].client_id
  owners    = [data.azurerm_client_config.current.object_id]
}

resource "azuread_application_pre_authorized" "spa" {
  count                = var.create_app_registrations ? 1 : 0
  application_id       = azuread_application.api[0].id
  authorized_client_id = azuread_application.spa[0].client_id
  permission_ids       = [random_uuid.api_scope.result]
}

# Pipeline role for the Databricks job identities (managed identity tokens then carry roles: ["Pipeline"]).
# Needs the deployer to own the API service principal (it does: owners above). If Graph refuses in your tenant,
# set assign_pipeline_role = false and assign the role in the portal.
resource "azuread_app_role_assignment" "pipeline" {
  for_each            = var.create_app_registrations && var.assign_pipeline_role ? toset(["quality", "lakehouse"]) : toset([])
  app_role_id         = random_uuid.role["Pipeline"].result
  principal_object_id = azurerm_user_assigned_identity.workload[each.key].principal_id
  resource_object_id  = azuread_service_principal.api[0].object_id
}
