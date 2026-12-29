package com.datatrust.integration;

import java.time.Instant;

public record OutboxEvent(String id, String type, String subject, String dataJson, Instant createdAt, String status,
        Instant sentAt, int attempts) {
}
