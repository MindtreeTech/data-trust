package com.datatrust.quality;

import java.time.Instant;

/** A check run as returned by {@code GET /check-runs}. */
public record CheckRun(long id, String runId, long ruleId, String ruleKey, int ruleVersion, String ruleName,
        String dimension, String severity, String datasetId, String dataset, Instant startedAt, Instant finishedAt,
        String status, String observedValue, String expectedValue, Long failedRowCount, Long totalRowCount,
        String resultText, double checkScore, boolean hasSample) {
}
