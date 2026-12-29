package com.datatrust.workflow;

import java.time.Instant;

record ApprovalRow(String id, String type, String datasetId, String qualifiedName, String domainCode,
        String domainOwnerId, String requestedById, String requestedByName, Instant requestedAt, String summary,
        String justification, String detailJson, String risk, String status, String approverId, String approverName,
        Instant decidedAt, String decisionReason) {
}
