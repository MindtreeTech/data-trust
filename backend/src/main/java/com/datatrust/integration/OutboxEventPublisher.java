package com.datatrust.integration;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes events to the outbox. {@code EVENTS_MODE=log}: status SENT immediately (local stand-in for Event Grid);
 * {@code EVENTS_MODE=eventgrid}: status PENDING, delivered by {@link EventGridRelay}.
 */
@Component
public class OutboxEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxEventPublisher.class);

    private final OutboxRepository outbox;
    private final JsonMapper json;
    private final Clock clock;
    private final boolean relay;

    public OutboxEventPublisher(OutboxRepository outbox, JsonMapper json, Clock clock, IntegrationProperties props) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
        this.relay = "eventgrid".equalsIgnoreCase(props.eventsMode());
    }

    @Override
    public String publish(String type, String subject, Map<String, ?> data) {
        String id = UUID.randomUUID().toString();
        outbox.insert(id, type, subject, json.writeValueAsString(data), clock.instant(), relay ? "PENDING" : "SENT");
        if (!relay) {
            log.info("event {} {} {}", type, subject, data);
        }
        return id;
    }
}
