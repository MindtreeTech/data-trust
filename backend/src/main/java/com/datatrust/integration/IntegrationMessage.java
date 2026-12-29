package com.datatrust.integration;

import java.time.Instant;

public record IntegrationMessage(long id, String channel, String subject, String payloadJson, String status,
        String externalRef, String error, Instant createdAt) {
}
