package com.datatrust.workflow;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class ApprovalDtos {

    private ApprovalDtos() {
    }

    /** Contract {@code Approval}. */
    public record Approval(String id, String type, String summary, String dataset, String datasetId,
            String requestedBy, String requestedById, Instant requestedAt, String age, String risk, String status) {
    }

    public record Impact(Integer downstreamAssets, String ownersNotified, String tests, String plannedRelease,
            String rollback) {
    }

    public record HistoryEntry(Instant at, String actor, String fromStatus, String toStatus, String note) {
    }

    public record ApprovalDetail(String id, String type, String summary, String dataset, String datasetId,
            String requestedBy, String requestedById, Instant requestedAt, String age, String risk, String status,
            String justification, String approver, Instant decidedAt, String decisionReason, Map<String, Object> detail,
            Impact impact, List<CertificationRules.Check> checks, List<HistoryEntry> history) {
    }

    public record CreateApproval(@NotBlank String type, @NotBlank String datasetId, @NotBlank String summary,
            Map<String, Object> detail, String justification) {
    }

    public record Decision(@NotBlank String decision, String reason) {
    }

    public record Resubmit(String note, Map<String, Object> detail) {
    }
}
