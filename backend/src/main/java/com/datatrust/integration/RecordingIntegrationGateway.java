package com.datatrust.integration;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records every message in {@code dt.integration_message}. In {@code log} mode the message is only recorded
 * (status LOGGED, a synthetic incident number); in {@code live} mode it is sent to the ServiceNow Table API
 * ({@code POST /api/now/table/incident}, basic auth from Key Vault references) or the Teams incoming webhook.
 */
public class RecordingIntegrationGateway implements IntegrationGateway {

    private static final Logger log = LoggerFactory.getLogger(RecordingIntegrationGateway.class);

    private final IntegrationMessageRepository messages;
    private final JsonMapper json;
    private final Clock clock;
    private final IntegrationProperties props;
    private final boolean live;
    private final RestClient http;

    public RecordingIntegrationGateway(IntegrationMessageRepository messages, JsonMapper json, Clock clock,
            IntegrationProperties props, boolean live) {
        this.messages = messages;
        this.json = json;
        this.clock = clock;
        this.props = props;
        this.live = live;
        this.http = RestClient.create();
    }

    @Override
    public String raiseIncident(Incident incident) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("short_description", incident.shortDescription());
        payload.put("description", incident.description());
        payload.put("urgency", "CRITICAL".equals(incident.severity()) ? "1" : "2");
        payload.put("impact", "CRITICAL".equals(incident.severity()) ? "1" : "2");
        payload.put("category", "Data quality");
        payload.put("assignment_group", incident.assignmentGroup());
        payload.put("correlation_id", incident.issueId());
        payload.put("u_dataset", incident.dataset());
        String body = json.writeValueAsString(payload);
        long id = messages.insert("SERVICENOW", incident.shortDescription(), body, "LOGGED", clock.instant());
        if (!live) {
            String ref = "INC%07d".formatted(40000 + id);
            messages.complete(id, "LOGGED", ref, null);
            log.info("ServiceNow (log mode) {} {}", ref, incident.shortDescription());
            return ref;
        }
        try {
            String response = http.post()
                    .uri(props.servicenowUrl().replaceAll("/+$", "") + "/api/now/table/incident")
                    .headers(h -> h.setBasicAuth(props.servicenowUser(), props.servicenowPassword()))
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .body(body).retrieve().body(String.class);
            JsonNode result = json.readTree(response == null ? "{}" : response).path("result");
            String ref = result.path("number").asString(null);
            messages.complete(id, "SENT", ref, null);
            return ref;
        } catch (RuntimeException ex) {
            log.warn("ServiceNow incident failed: {}", ex.getMessage());
            messages.complete(id, "FAILED", null, ex.getMessage());
            return null;
        }
    }

    @Override
    public void notifyTeams(TeamsMessage message) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("@type", "MessageCard");
        card.put("@context", "https://schema.org/extensions");
        card.put("summary", message.title());
        card.put("title", message.title());
        card.put("text", message.text());
        if (message.link() != null) {
            card.put("potentialAction", java.util.List.of(Map.of("@type", "OpenUri", "name", "Open in DataTrust",
                    "targets", java.util.List.of(Map.of("os", "default", "uri", message.link())))));
        }
        card.put("audience", message.audience());
        String body = json.writeValueAsString(card);
        long id = messages.insert("TEAMS", message.title(), body, "LOGGED", clock.instant());
        if (!live) {
            log.info("Teams (log mode) {}", message.title());
            return;
        }
        try {
            http.post().uri(props.teamsWebhookUrl()).header("Content-Type", "application/json")
                    .body(body).retrieve().toBodilessEntity();
            messages.complete(id, "SENT", null, null);
        } catch (RuntimeException ex) {
            log.warn("Teams webhook failed: {}", ex.getMessage());
            messages.complete(id, "FAILED", null, ex.getMessage());
        }
    }
}
