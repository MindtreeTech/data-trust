package com.datatrust.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code EVENTS_MODE=log|eventgrid}, {@code INTEGRATION_MODE=log|live}. Credentials come from managed identity
 * (Event Grid) or Key Vault references in env (ServiceNow user/password, Teams webhook URL).
 */
@ConfigurationProperties("dt.integration")
public record IntegrationProperties(String eventsMode, String mode, String eventgridEndpoint, String servicenowUrl,
        String servicenowUser, String servicenowPassword, String teamsWebhookUrl, String portalUrl) {
}
