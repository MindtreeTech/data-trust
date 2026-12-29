package com.datatrust.catalogue;

import java.time.Instant;

/** Contract {@code DatasetSummary}. */
public record DatasetSummary(String id, String qualifiedName, String name, String description, String domain,
        String domainName, String owner, String source, String layer, Double qualityScore, String certification,
        Long freshnessHours, Instant lastLoadAt) {
}
