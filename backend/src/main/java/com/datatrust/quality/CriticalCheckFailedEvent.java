package com.datatrust.quality;

/** Published (synchronously, inside the ingestion transaction) when a CRITICAL check fails. */
public record CriticalCheckFailedEvent(String datasetId, String qualifiedName, String ruleKey, String ruleName,
        long checkRunId, String issueId, String resultText) {
}
