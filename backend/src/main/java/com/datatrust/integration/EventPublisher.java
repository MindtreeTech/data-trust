package com.datatrust.integration;

import java.util.Map;

/**
 * Port for quality events (Event Grid CloudEvents in Azure). Every event is written to {@code dt.outbox_event}
 * in the caller's transaction; {@code log} mode marks it SENT at once, {@code eventgrid} mode relays it.
 */
public interface EventPublisher {

    String TYPE_CHECK_FAILED = "DataTrust.Quality.CheckFailed";
    String TYPE_CERTIFICATION_CHANGED = "DataTrust.Certification.Changed";
    String TYPE_ISSUE_CREATED = "DataTrust.Issue.Created";

    String publish(String type, String subject, Map<String, ?> data);
}
