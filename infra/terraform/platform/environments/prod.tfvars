# DataTrust - Azure prod environment (live data, Australia East; recovery plan for Australia Southeast).
environment = "prod"
location    = "australiaeast"
dr_location = "australiasoutheast"

tags = {
  cost_centre = "data-office"
  owner       = "datatrust-platform"
  data        = "live"
}

address_space = {
  hub        = "10.68.0.0/22"
  app_spoke  = "10.69.0.0/20"
  data_spoke = "10.70.0.0/20"
}

# Design: firewall-controlled outbound, VPN to on-premises sources, Bastion for operators.
enable_firewall    = true
firewall_sku_tier  = "Standard"
enable_vpn_gateway = true
# onprem_vpn = { gateway_ip = "203.0.113.10", address_space = ["192.168.0.0/16"] } # + GitHub secret VPN_SHARED_KEY
enable_bastion = true

enable_apim       = true
apim_sku          = "Premium_1" # SLA; Developer has none
enable_front_door = true

# Self-hosted runners inside the VNet are recommended for prod; then set this to false.
acr_public_network_access = true

sql_sku         = "GP_Gen5_2" # provisioned, zone redundant, geo-redundant backups
sql_max_size_gb = 64
search_sku      = "standard"

enable_purview = true

integration_mode       = "live"
servicenow_url         = "" # e.g. https://<instance>.service-now.com
firewall_allowed_fqdns = []

adf_ingest_interval_minutes = 60

enable_defender    = true
log_retention_days = 90

monthly_budget        = 12000
budget_contact_emails = ["datatrust-platform@example.com"]
