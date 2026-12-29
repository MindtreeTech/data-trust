package com.datatrust.integration;

/**
 * Port to ServiceNow (incidents) and Microsoft Teams (alerts). Every message is recorded in
 * {@code dt.integration_message}; {@code INTEGRATION_MODE=log} only records it, {@code live} also sends it.
 * Implementations never throw on delivery failure: the failure is recorded on the message.
 */
public interface IntegrationGateway {

    record Incident(String shortDescription, String description, String severity, String dataset, String issueId,
            String assignmentGroup) {
    }

    record TeamsMessage(String title, String text, String link, String audience) {
    }

    /** Raises a ServiceNow incident and returns its number (e.g. {@code INC0041021}), or null if it failed. */
    String raiseIncident(Incident incident);

    void notifyTeams(TeamsMessage message);
}
