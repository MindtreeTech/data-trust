# DataTrust - Azure test environment (system, integration and UAT testing with masked data).
environment = "test"
location    = "australiaeast"

tags = {
  cost_centre = "data-office"
  owner       = "datatrust-platform"
  data        = "masked"
}

address_space = {
  hub        = "10.64.0.0/22"
  app_spoke  = "10.65.0.0/20"
  data_spoke = "10.66.0.0/20"
}

enable_firewall    = false
enable_vpn_gateway = false # turn on to test on-premises sources (set onprem_vpn and the VPN_SHARED_KEY secret)
enable_bastion     = false

enable_apim       = true
apim_sku          = "Developer_1"
enable_front_door = true

sql_sku    = "GP_S_Gen5_2"
search_sku = "basic"

enable_purview = true

integration_mode = "live" # point at the ServiceNow sub-production instance
servicenow_url   = ""     # e.g. https://<instance>-test.service-now.com

adf_ingest_interval_minutes = 60

enable_defender = false

monthly_budget        = 3000
budget_contact_emails = ["datatrust-platform@example.com"]
