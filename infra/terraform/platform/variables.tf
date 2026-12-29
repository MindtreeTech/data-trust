# ---------------------------------------------------------------- environment
variable "subscription_id" {
  description = "Azure subscription for this environment (TF_VAR_subscription_id from the AZURE_SUBSCRIPTION_ID variable)."
  type        = string
}

variable "environment" {
  description = "Environment short name: dev (synthetic data), test (masked data) or prod (live)."
  type        = string
  validation {
    condition     = contains(["dev", "test", "prod"], var.environment)
    error_message = "environment must be dev, test or prod."
  }
}

variable "location" {
  description = "Primary region (design: Australia East; recovery plan for Australia Southeast)."
  type        = string
  default     = "australiaeast"
}

variable "dr_location" {
  description = "Recovery region used for geo-redundant backups and the DR runbook (not deployed actively)."
  type        = string
  default     = "australiasoutheast"
}

variable "prefix" {
  description = "Short workload prefix used in resource names."
  type        = string
  default     = "dt"
}

variable "tags" {
  description = "Extra tags applied to every resource."
  type        = map(string)
  default     = {}
}

# ---------------------------------------------------------------- network
variable "address_space" {
  description = "Address spaces for the hub and the two spokes."
  type = object({
    hub        = string
    app_spoke  = string
    data_spoke = string
  })
  default = {
    hub        = "10.60.0.0/22"
    app_spoke  = "10.61.0.0/20"
    data_spoke = "10.62.0.0/20"
  }
}

variable "enable_firewall" {
  description = <<-EOT
    Deploy Azure Firewall in the hub and route spoke-to-spoke and Container Apps outbound traffic through it
    (design: firewall-controlled outbound). Off in dev for cost (~AUD 1,400/month for Standard).
    When off, the spokes are peered directly.
  EOT
  type        = bool
  default     = false
}

variable "firewall_sku_tier" {
  description = "Azure Firewall tier: Standard or Premium (TLS inspection, IDPS)."
  type        = string
  default     = "Standard"
  validation {
    condition     = contains(["Standard", "Premium"], var.firewall_sku_tier)
    error_message = "firewall_sku_tier must be Standard or Premium."
  }
}

variable "firewall_allowed_fqdns" {
  description = "Extra outbound FQDNs the Container Apps may reach through the firewall (e.g. the ServiceNow instance)."
  type        = list(string)
  default     = []
}

variable "enable_vpn_gateway" {
  description = "Deploy a VPN gateway in the hub for on-premises file and SQL sources (takes ~45 minutes)."
  type        = bool
  default     = false
}

variable "vpn_gateway_sku" {
  description = "VPN gateway SKU (zone-redundant AZ SKUs are the supported ones for new gateways)."
  type        = string
  default     = "VpnGw1AZ"
}

variable "onprem_vpn" {
  description = <<-EOT
    On-premises site for a site-to-site connection (needs enable_vpn_gateway). The shared key is passed
    separately in vpn_shared_key (GitHub secret VPN_SHARED_KEY -> TF_VAR_vpn_shared_key), never in tfvars.
  EOT
  type = object({
    gateway_ip    = string
    address_space = list(string)
  })
  default = null
}

variable "vpn_shared_key" {
  description = "IPsec shared key for the on-premises connection."
  type        = string
  default     = null
  sensitive   = true
}

variable "enable_bastion" {
  description = "Deploy Azure Bastion in the hub for operator access."
  type        = bool
  default     = false
}

variable "deployer_ip_ranges" {
  description = <<-EOT
    Public IP ranges (CIDR) allowed through the Key Vault firewall when the vault is first created, so Terraform can
    write the secret placeholders. Later runs open the firewall for their own runner IP (infra/scripts/kv-firewall.sh).
    Use self-hosted runners inside the VNet to remove this.
  EOT
  type        = list(string)
  default     = []
}

# ---------------------------------------------------------------- edge
variable "enable_apim" {
  description = "Deploy API Management (internal VNet mode) between the portal and the backend."
  type        = bool
  default     = true
}

variable "apim_sku" {
  description = "API Management SKU (Developer_1 for dev/test, Premium_1 for prod: SLA + VNet injection)."
  type        = string
  default     = "Developer_1"
}

variable "apim_publisher_email" {
  description = "Publisher email for API Management notifications."
  type        = string
  default     = "platform-team@example.com"
}

variable "apim_rate_limit_per_minute" {
  description = "Calls per minute per caller (token subject, else client IP) allowed through API Management."
  type        = number
  default     = 600
}

variable "enable_front_door" {
  description = "Deploy Front Door Premium + WAF with Private Link to the Container Apps environment."
  type        = bool
  default     = true
}

variable "acr_public_network_access" {
  description = "Allow the registry's public endpoint (needed for GitHub-hosted runners to push images)."
  type        = bool
  default     = true
}

# ---------------------------------------------------------------- data services
variable "sql_sku" {
  description = "Azure SQL Database SKU (GP_S_* = serverless with auto-pause)."
  type        = string
  default     = "GP_S_Gen5_2"
}

variable "sql_max_size_gb" {
  type    = number
  default = 32
}

variable "sql_entra_admin" {
  description = "Microsoft Entra admin for Azure SQL (a group is recommended). Defaults to the deploying identity."
  type = object({
    login_username = string
    object_id      = string
  })
  default = null
}

variable "search_sku" {
  description = "Azure AI Search SKU (basic is the smallest that supports private endpoints)."
  type        = string
  default     = "basic"
}

variable "search_index_name" {
  description = "Catalogue index name (the backend creates it; SEARCH_INDEX)."
  type        = string
  default     = "datatrust-catalogue"
}

variable "enable_purview" {
  description = <<-EOT
    Create a Microsoft Purview account (open question in the design: licensing / reuse of an enterprise account).
    When false, the backend runs with CATALOG_SOURCE=seed unless existing_purview_endpoint is set.
  EOT
  type        = bool
  default     = true
}

variable "existing_purview_endpoint" {
  description = "Use an existing (e.g. enterprise-wide) Purview account instead: its endpoint, https://<account>.purview.azure.com."
  type        = string
  default     = ""
}

variable "enable_quality_events_queue" {
  description = "Subscribe a storage queue (quality-events) to the Event Grid topic as a placeholder consumer."
  type        = bool
  default     = true
}

variable "databricks_sku" {
  description = "Databricks workspace SKU (premium is needed for Unity Catalog)."
  type        = string
  default     = "premium"
}

variable "snowflake_private_link" {
  description = <<-EOT
    Snowflake Private Link (external service): the privatelink-pls-id alias from SYSTEM$GET_PRIVATELINK_CONFIG()
    and the Snowflake host names to register in privatelink.snowflakecomputing.com. The connection is approved
    by Snowflake support. null = not created.
  EOT
  type = object({
    service_alias = string
    hostnames     = list(string)
  })
  default = null
}

variable "adf_ingest_interval_minutes" {
  description = "How often the Data Factory placeholder pipeline moves landing files into the lake (0 = no trigger)."
  type        = number
  default     = 60
}

# ---------------------------------------------------------------- applications
variable "create_app_registrations" {
  description = "Create the Entra ID app registrations for the API (with DataTrust app roles) and the portal (needs Graph permission)."
  type        = bool
  default     = true
}

variable "assign_pipeline_role" {
  description = "Give the quality-engine and lakehouse identities the Pipeline app role on the API registration."
  type        = bool
  default     = true
}

variable "existing_app_registrations" {
  description = "Use existing app registrations instead of creating them (when create_app_registrations = false)."
  type = object({
    api_audience  = string
    spa_client_id = string
  })
  default = null
}

variable "container_images" {
  description = "Initial images per app (backend, web). The deploy-apps workflow replaces them; Terraform ignores later image changes."
  type        = map(string)
  default     = {}
}

variable "backend_scale" {
  description = "Backend replicas. The design runs one replica (Spring @Scheduled jobs, no ShedLock), so keep max at 1."
  type = object({
    min = number
    max = number
  })
  default = { min = 1, max = 1 }
}

variable "integration_mode" {
  description = "Backend INTEGRATION_MODE: live (ServiceNow + Teams) or log (rows in dt.integration_message only)."
  type        = string
  default     = "live"
  validation {
    condition     = contains(["live", "log"], var.integration_mode)
    error_message = "integration_mode must be live or log."
  }
}

variable "servicenow_url" {
  description = "ServiceNow instance URL (SERVICENOW_URL). Credentials are Key Vault secrets servicenow-user / servicenow-password."
  type        = string
  default     = ""
}

variable "business_timezone" {
  description = "BUSINESS_TZ for SLA business hours."
  type        = string
  default     = "Australia/Sydney"
}

# ---------------------------------------------------------------- security and cost
variable "enable_defender" {
  description = <<-EOT
    Turn on Microsoft Defender for Cloud plans. These are SUBSCRIPTION-wide: enable in exactly one environment
    per subscription (prod), or manage them centrally instead.
  EOT
  type        = bool
  default     = false
}

variable "defender_plans" {
  description = "Defender for Cloud plans (resource_type values) to turn on when enable_defender = true."
  type        = list(string)
  default     = ["KeyVaults", "StorageAccounts", "SqlServers", "Containers", "Arm", "CloudPosture", "Api"]
}

variable "log_retention_days" {
  type    = number
  default = 30
}

variable "monthly_budget" {
  description = "Monthly budget (in the billing currency) per resource group; 0 disables budgets."
  type        = number
  default     = 0
}

variable "budget_contact_emails" {
  description = "Recipients of budget alerts."
  type        = list(string)
  default     = []
}
