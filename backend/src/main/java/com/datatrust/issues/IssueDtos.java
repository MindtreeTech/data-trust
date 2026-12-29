package com.datatrust.issues;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;

public final class IssueDtos {

    private IssueDtos() {
    }

    /** Contract {@code Issue}. */
    public record Issue(String id, String title, String dataset, String datasetId, String domain, String severity,
            String owner, String ownerId, String assignee, String assigneeId, Instant slaDueAt, String slaState,
            String slaText, String status, String origin, Instant createdAt, String servicenowRef) {
    }

    public record HistoryEntry(Instant at, String actor, String fromStatus, String toStatus, String note) {
    }

    public record IssueDetail(String id, String title, String dataset, String datasetId, String domain,
            String severity, String owner, String ownerId, String assignee, String assigneeId, Instant slaDueAt,
            String slaState, String slaText, String status, String origin, Instant createdAt, String servicenowRef,
            String description, String rootCause, Instant resolvedAt, Long checkRunId, List<HistoryEntry> history) {
    }

    public record Summary(long open, long mine, long pastSla) {
    }

    public record CreateIssue(@NotBlank String title, String description, @NotBlank String datasetId,
            @NotBlank String severity) {
    }

    public record PatchIssue(String status, String assigneeId, String rootCause, String note) {
    }

    public record IssueQuery(String status, boolean mine, boolean pastSla, String domain, String severity, int page,
            int size) {
    }
}
