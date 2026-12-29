package com.datatrust.workflow;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.ApiException;
import com.datatrust.common.audit.AuditService;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.lineage.LineageService;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Visibility;
import com.datatrust.workflow.ApprovalDtos.Approval;
import com.datatrust.workflow.ApprovalDtos.ApprovalDetail;
import com.datatrust.workflow.ApprovalDtos.CreateApproval;
import com.datatrust.workflow.ApprovalDtos.Decision;
import com.datatrust.workflow.ApprovalDtos.Impact;
import com.datatrust.workflow.ApprovalDtos.Resubmit;
import com.datatrust.workflow.ApprovalStateMachine.Action;
import com.datatrust.workflow.ApprovalStateMachine.Status;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Access, certification and schema-change approvals (FR-7). Every decision is audited. */
@Service
public class ApprovalService {

    public static final String SELF_APPROVAL = "The requester cannot approve their own change.";
    static final Set<String> TYPES = Set.of("ACCESS", "CERTIFICATION", "SCHEMA_CHANGE");

    private final ApprovalRepository repo;
    private final CatalogueService catalogue;
    private final LineageService lineage;
    private final CertificationService certification;
    private final IntegrationGateway integration;
    private final AuditService audit;
    private final JsonMapper json;
    private final Clock clock;

    public ApprovalService(ApprovalRepository repo, CatalogueService catalogue, LineageService lineage,
            CertificationService certification, IntegrationGateway integration, AuditService audit, JsonMapper json,
            Clock clock) {
        this.repo = repo;
        this.catalogue = catalogue;
        this.lineage = lineage;
        this.certification = certification;
        this.integration = integration;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    /**
     * {@code mine=true}: pending requests waiting for the caller's decision (caller owns the dataset's domain, or is
     * a steward/admin; never their own requests). Otherwise: requests the caller made or may decide.
     */
    public List<Approval> list(CurrentUser user, String status, boolean mine) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        p.put("uid", user.id());
        StringBuilder w = new StringBuilder(Visibility.predicate("d"));
        String s = status == null || status.isBlank() ? "PENDING" : status.toUpperCase();
        if (!"ALL".equals(s)) {
            try {
                Status.valueOf(s);
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("Unknown status '" + status + "'.");
            }
            w.append(" AND a.status = :status");
            p.put("status", s);
        }
        boolean broad = user.isAdmin() || user.isSteward();
        if (mine) {
            w.append(" AND a.status = 'PENDING' AND a.requested_by <> :uid");
            if (!broad) {
                w.append(" AND dm.owner_person_id = :uid");
            }
        } else if (!broad) {
            w.append(" AND (a.requested_by = :uid OR dm.owner_person_id = :uid)");
        }
        Instant now = clock.instant();
        return repo.list(w.toString(), p).stream().map(r -> toApproval(r, now)).toList();
    }

    public ApprovalDetail get(CurrentUser user, String id) {
        ApprovalRow r = requireVisible(user, id);
        return toDetail(r);
    }

    @Transactional
    public Approval create(CurrentUser user, CreateApproval req) {
        String type = req.type().toUpperCase();
        if (!TYPES.contains(type)) {
            throw ApiException.badRequest("Type must be ACCESS, CERTIFICATION or SCHEMA_CHANGE.");
        }
        DatasetRef d = catalogue.requireVisible(user, req.datasetId());
        Map<String, Object> detail = req.detail() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(req.detail());
        int downstream = lineage.downstreamCount(d.id());
        if ("SCHEMA_CHANGE".equals(type)) {
            Object declared = detail.get("downstreamAssets");
            if (declared instanceof Number n) {
                downstream = Math.max(downstream, n.intValue());
            }
            detail.putIfAbsent("downstreamAssets", downstream);
        }
        String risk = RiskPolicy.risk(type, d.classification(), downstream);
        String id = repo.nextId();
        Instant now = clock.instant();
        repo.insert(id, type, d.id(), user.id(), now, req.summary(), req.justification(),
                json.writeValueAsString(detail), risk);
        repo.addEvent(id, now, user.id(), null, "PENDING", req.justification());
        if ("CERTIFICATION".equals(type) && "NOT_CERTIFIED".equals(d.certificationStatus())) {
            catalogue.setCertificationStatus(d.id(), "IN_REVIEW");
        }
        audit.record(user.id(), "APPROVAL_REQUESTED", "approval_request", id,
                Map.of("type", type, "dataset", d.qualifiedName(), "risk", risk));
        return toApproval(repo.find(id).orElseThrow(), now);
    }

    @Transactional
    public Approval decide(CurrentUser user, String id, Decision decision) {
        ApprovalRow r = requireVisible(user, id);
        Action action;
        try {
            action = Action.valueOf(decision.decision().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Decision must be APPROVE, REJECT or REQUEST_INFO.");
        }
        if (action == Action.RESUBMIT) {
            throw ApiException.badRequest("Use POST /approvals/{id}/resubmit to resubmit a request.");
        }
        if (r.requestedById().equals(user.id())) {
            throw ApiException.forbidden(SELF_APPROVAL);
        }
        if (!mayDecide(user, r)) {
            throw ApiException.forbidden(
                    "Only the dataset's domain owner, a steward (certification) or an admin can decide this request.");
        }
        Status from = Status.valueOf(r.status());
        Status to = ApprovalStateMachine.next(from, action).orElseThrow(() -> ApiException.conflict(
                "A " + r.status() + " request cannot be " + action.name().toLowerCase().replace('_', ' ') + "d."));
        if (action != Action.APPROVE && (decision.reason() == null || decision.reason().isBlank())) {
            throw ApiException.badRequest("A reason is required to reject or request information.");
        }
        DatasetRef d = catalogue.require(r.datasetId());
        if (action == Action.APPROVE && "CERTIFICATION".equals(r.type())) {
            var checks = certification.evaluate(d);
            var unmet = CertificationRules.unmetMessages(checks);
            if (!unmet.isEmpty()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "Unprocessable request",
                        "Certification checks not met", unmet);
            }
            certification.certify(d, user.id(), "Approved " + r.id());
        }
        if (action == Action.APPROVE && "SCHEMA_CHANGE".equals(r.type())) {
            lineage.recordChange(d.id(), "Approved schema change: " + r.summary());
        }
        if (action == Action.REJECT && "CERTIFICATION".equals(r.type()) && "IN_REVIEW".equals(d.certificationStatus())) {
            catalogue.setCertificationStatus(d.id(), "NOT_CERTIFIED");
        }
        Instant now = clock.instant();
        repo.decide(r.id(), to.name(), user.id(), now, decision.reason());
        repo.addEvent(r.id(), now, user.id(), from.name(), to.name(), decision.reason());
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("decision", action.name());
        auditDetail.put("from", from.name());
        auditDetail.put("to", to.name());
        auditDetail.put("type", r.type());
        auditDetail.put("dataset", r.qualifiedName());
        auditDetail.put("reason", decision.reason());
        audit.record(user.id(), "APPROVAL_DECISION", "approval_request", r.id(), auditDetail);
        integration.notifyTeams(new IntegrationGateway.TeamsMessage("Request " + r.id() + " " + to.name().toLowerCase(),
                r.type() + " " + r.summary() + " on " + r.qualifiedName() + " was " + to.name().toLowerCase() + " by "
                        + user.name() + (decision.reason() == null ? "." : ": " + decision.reason()),
                null, r.requestedByName()));
        return toApproval(repo.find(r.id()).orElseThrow(), now);
    }

    @Transactional
    public Approval resubmit(CurrentUser user, String id, Resubmit body) {
        ApprovalRow r = requireVisible(user, id);
        if (!r.requestedById().equals(user.id())) {
            throw ApiException.forbidden("Only the requester can resubmit a request.");
        }
        Status from = Status.valueOf(r.status());
        Status to = ApprovalStateMachine.next(from, Action.RESUBMIT)
                .orElseThrow(() -> ApiException.conflict("Only requests waiting for information can be resubmitted."));
        String detailJson = null;
        if (body != null && body.detail() != null) {
            Map<String, Object> merged = new LinkedHashMap<>(parse(r.detailJson()));
            merged.putAll(body.detail());
            detailJson = json.writeValueAsString(merged);
        }
        Instant now = clock.instant();
        repo.resubmit(r.id(), detailJson);
        repo.addEvent(r.id(), now, user.id(), from.name(), to.name(), body == null ? null : body.note());
        audit.record(user.id(), "APPROVAL_RESUBMITTED", "approval_request", r.id(), Map.of("type", r.type()));
        return toApproval(repo.find(r.id()).orElseThrow(), now);
    }

    boolean mayDecide(CurrentUser user, ApprovalRow r) {
        if (user.isAdmin()) {
            return true;
        }
        if (user.id().equals(r.domainOwnerId())) {
            return true;
        }
        return user.isSteward() && "CERTIFICATION".equals(r.type());
    }

    private ApprovalRow requireVisible(CurrentUser user, String id) {
        ApprovalRow r = repo.find(id).orElseThrow(() -> ApiException.notFound("Approval " + id));
        DatasetRef d = catalogue.find(r.datasetId()).orElseThrow(() -> ApiException.notFound("Approval " + id));
        boolean involved = r.requestedById().equals(user.id()) || user.id().equals(r.domainOwnerId())
                || user.isAdmin() || user.isSteward();
        if (!catalogue.canSee(user, d) || !involved) {
            throw ApiException.notFound("Approval " + id);
        }
        return r;
    }

    Approval toApproval(ApprovalRow r, Instant now) {
        return new Approval(r.id(), r.type(), r.summary(), r.qualifiedName(), r.datasetId(), r.requestedByName(),
                r.requestedById(), r.requestedAt(), age(r.requestedAt(), now), r.risk(), r.status());
    }

    private ApprovalDetail toDetail(ApprovalRow r) {
        Instant now = clock.instant();
        Map<String, Object> detail = parse(r.detailJson());
        DatasetRef d = catalogue.require(r.datasetId());
        int downstream = lineage.downstreamCount(d.id());
        Impact impact;
        List<CertificationRules.Check> checks;
        switch (r.type()) {
            case "SCHEMA_CHANGE" -> {
                Object declared = detail.get("downstreamAssets");
                int n = declared instanceof Number num ? num.intValue() : downstream;
                impact = new Impact(n, str(detail.get("ownersNotified")), str(detail.get("tests")),
                        str(detail.get("plannedRelease")), str(detail.get("rollback")));
                checks = List.of(
                        new CertificationRules.Check("Tests passed", "Passed".equalsIgnoreCase(impact.tests()), impact.tests()),
                        new CertificationRules.Check("Downstream owners notified", allNotified(impact.ownersNotified()),
                                impact.ownersNotified()),
                        new CertificationRules.Check("Rollback plan", impact.rollback() != null
                                && !impact.rollback().isBlank(), impact.rollback()));
            }
            case "CERTIFICATION" -> {
                impact = new Impact(downstream, null, null, null, null);
                checks = certification.evaluate(d);
            }
            default -> {
                impact = new Impact(downstream, null, null, null, null);
                checks = List.of(
                        new CertificationRules.Check("Named owner", d.ownerId() != null, d.ownerName()),
                        new CertificationRules.Check("Justification provided",
                                r.justification() != null && !r.justification().isBlank(), null),
                        new CertificationRules.Check("Classification", true, d.classification()));
            }
        }
        return new ApprovalDetail(r.id(), r.type(), r.summary(), r.qualifiedName(), r.datasetId(), r.requestedByName(),
                r.requestedById(), r.requestedAt(), age(r.requestedAt(), now), r.risk(), r.status(), r.justification(),
                r.approverName(), r.decidedAt(), r.decisionReason(), detail, impact, checks, repo.history(r.id()));
    }

    static boolean allNotified(String ownersNotified) {
        if (ownersNotified == null) {
            return false;
        }
        String[] parts = ownersNotified.split("\\s+of\\s+");
        return parts.length == 2 && parts[0].trim().equals(parts[1].trim());
    }

    /** "12 min", "5 h", "1 day", "2 days". */
    static String age(Instant from, Instant now) {
        if (from == null) {
            return null;
        }
        Duration d = Duration.between(from, now);
        if (d.isNegative()) {
            d = Duration.ZERO;
        }
        if (d.toMinutes() < 60) {
            return Math.max(1, d.toMinutes()) + " min";
        }
        if (d.toHours() < 24) {
            return d.toHours() + " h";
        }
        long days = d.toDays();
        return days + (days == 1 ? " day" : " days");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String s) {
        if (s == null || s.isBlank()) {
            return new LinkedHashMap<>();
        }
        return json.readValue(s, LinkedHashMap.class);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
