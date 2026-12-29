package com.datatrust.quality;

import java.time.Instant;

public record QualityRule(long id, String ruleKey, int version, String datasetId, String datasetQualifiedName,
        String name, Dimension dimension, String severity, String expectationType, String configJson, String gitPath,
        String gitCommit, String reviewedBy, boolean active, boolean blocksPublication, String lastStatus,
        Instant lastRunAt) {
}
