package com.datatrust.issues;

import java.time.Instant;
import java.util.Set;

record IssueRow(String id, String title, String description, String datasetId, String qualifiedName,
        String domainCode, String severity, String status, String ownerId, String ownerName, String assigneeId,
        String assigneeName, String createdBy, Instant createdAt, Instant slaDueAt, Instant resolvedAt,
        String rootCause, String origin, Long checkRunId, String ruleKey, String servicenowRef) {

    static final Set<String> CLOSED = Set.of("RESOLVED", "CLOSED");

    boolean closed() {
        return CLOSED.contains(status);
    }
}
