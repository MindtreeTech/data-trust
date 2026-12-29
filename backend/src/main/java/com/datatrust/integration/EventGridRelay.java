package com.datatrust.integration;

import com.datatrust.common.azure.AzureTokens;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Delivers PENDING outbox events to an Event Grid topic as a CloudEvents 1.0 batch, authenticating with the
 * managed identity (scope {@code https://eventgrid.azure.net/.default}). Active only when {@code EVENTS_MODE=eventgrid}.
 */
@Component
@ConditionalOnProperty(name = "dt.integration.events-mode", havingValue = "eventgrid")
public class EventGridRelay {

    private static final Logger log = LoggerFactory.getLogger(EventGridRelay.class);
    private static final int MAX_ATTEMPTS = 10;

    private final OutboxRepository outbox;
    private final AzureTokens tokens;
    private final JsonMapper json;
    private final Clock clock;
    private final String endpoint;
    private final RestClient http = RestClient.create();

    public EventGridRelay(OutboxRepository outbox, AzureTokens tokens, JsonMapper json, Clock clock,
            IntegrationProperties props) {
        this.outbox = outbox;
        this.tokens = tokens;
        this.json = json;
        this.clock = clock;
        this.endpoint = props.eventgridEndpoint();
    }

    @Scheduled(fixedDelayString = "${dt.integration.relay-interval:PT15S}")
    public void relay() {
        if (endpoint == null || endpoint.isBlank()) {
            return;
        }
        List<OutboxEvent> batch = outbox.pending(100);
        if (batch.isEmpty()) {
            return;
        }
        List<Map<String, Object>> events = new ArrayList<>();
        for (OutboxEvent e : batch) {
            Map<String, Object> ce = new LinkedHashMap<>();
            ce.put("specversion", "1.0");
            ce.put("id", e.id());
            ce.put("type", e.type());
            ce.put("source", "/datatrust/backend");
            ce.put("subject", e.subject());
            ce.put("time", e.createdAt().toString());
            ce.put("datacontenttype", "application/json");
            ce.put("data", json.readTree(e.dataJson()));
            events.add(ce);
        }
        try {
            http.post().uri(endpoint)
                    .header("Authorization", "Bearer " + tokens.token("https://eventgrid.azure.net/.default"))
                    .contentType(MediaType.parseMediaType("application/cloudevents-batch+json; charset=utf-8"))
                    .body(json.writeValueAsString(events))
                    .retrieve().toBodilessEntity();
            batch.forEach(e -> outbox.markSent(e.id(), clock.instant()));
        } catch (RuntimeException ex) {
            log.warn("Event Grid delivery failed for {} events: {}", batch.size(), ex.getMessage());
            batch.forEach(e -> outbox.markAttemptFailed(e.id(), MAX_ATTEMPTS));
        }
    }
}
