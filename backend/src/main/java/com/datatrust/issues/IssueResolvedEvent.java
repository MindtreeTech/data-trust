package com.datatrust.issues;

/** Published (synchronously, in the update transaction) when an issue moves to RESOLVED or CLOSED. */
public record IssueResolvedEvent(String issueId, String datasetId, String severity, String actor) {
}
