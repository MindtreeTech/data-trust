# DataTrust - Azure dev environment (synthetic data).
# subscription_id is supplied by the pipeline (TF_VAR_subscription_id from the AZURE_SUBSCRIPTION_ID variable).
environment = "dev"
location    = "australiaeast"

tags = {
  cost_centre = "data-office"
  owner       = "datatrust-platform"
  data        = "synthetic"
}

address_space = {
  hub        = "10.60.0.0/22"
  app_spoke  = "10.61.0.0/20"
  data_spoke = "10.62.0.0/20"
}

# Cost: no firewall, VPN gateway or Bastion in dev (spokes peered directly).
enable_firewall    = false
enable_vpn_gateway = false
enable_bastion     = false

enable_apim       = true # Developer SKU, internal VNet mode (first deployment takes 45-60 minutes)
apim_sku          = "Developer_1"
enable_front_door = true

sql_sku    = "GP_S_Gen5_2" # serverless, auto-pauses after 60 idle minutes
search_sku = "basic"

# Purview: design open question (licensing / reuse of the enterprise account). Set false, or set
# existing_purview_endpoint, to run the backend with CATALOG_SOURCE=seed / an existing account.
enable_purview = true

integration_mode = "log" # dev: ServiceNow/Teams messages only recorded in dt.integration_message
servicenow_url   = ""

adf_ingest_interval_minutes = 60

enable_defender = false # subscription-wide; enabled from prod

monthly_budget        = 2500
budget_contact_emails = ["datatrust-platform@example.com"]
