package com.datatrust.issues;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.ApiException;
import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import com.datatrust.common.person.PersonService;
import com.datatrust.common.time.BusinessCalendar;
import com.datatrust.integration.EventPublisher;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.issues.IssueDtos.CreateIssue;
import com.datatrust.issues.IssueDtos.Issue;
import com.datatrust.issues.IssueDtos.IssueDetail;
import com.datatrust.issues.IssueDtos.IssueQuery;
import com.datatrust.issues.IssueDtos.PatchIssue;
import com.datatrust.issues.IssueDtos.Summary;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Roles;
import com.datatrust.security.Visibility;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issue tracking against SLAs (FR-6). Public API of the issues module. */
@Service
public class IssueService {

    public static final Set<String> STATUSES = Set.of("OPEN", "ASSIGNED", "INVESTIGATING", "FIX_IN_TEST",
            "WAITING_ON_SOURCE", "RESOLVED", "CLOSED");
    public static final Set<String> SEVERITIES = Set.of("CRITICAL", "MEDIUM", "LOW");
    static final String OPEN_PREDICATE = "i.status NOT IN ('RESOLVED','CLOSED')";

    /** A failed check that should raise (or reuse) an issue. */
    public record CheckIssue(DatasetRef dataset, String ruleKey, String ruleName, String severity, long checkRunId,
            String resultText, String actor) {
    }

    public record RaisedIssue(String id, boolean created) {
    }

    private final IssueRepository repo;
    private final CatalogueService catalogue;
    private final PersonService people;
    private final IntegrationGateway integration;
    private final EventPublisher events;
    private final ApplicationEventPublisher appEvents;
    private final SlaPolicy sla;
    private final Clock clock;

    public IssueService(IssueRepository repo, CatalogueService catalogue, PersonService people,
            IntegrationGateway integration, EventPublisher events, ApplicationEventPublisher appEvents,
            BusinessCalendar calendar, Clock clock) {
        this.repo = repo;
        this.catalogue = catalogue;
        this.people = people;
        this.integration = integration;
        this.events = events;
        this.appEvents = appEvents;
        this.sla = new SlaPolicy(calendar);
        this.clock = clock;
    }

    public PageResult<Issue> list(CurrentUser user, IssueQuery q) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        String where = filter(user, q, p);
        Instant now = clock.instant();
        return repo.page(where, p, q.page(), q.size()).map(r -> toIssue(r, now));
    }

    private String filter(CurrentUser user, IssueQuery q, Map<String, Object> p) {
        StringBuilder w = new StringBuilder(Visibility.predicate("d"));
        String status = q.status() == null || q.status().isBlank() ? "open" : q.status();
        if ("open".equalsIgnoreCase(status)) {
            w.append(" AND ").append(OPEN_PREDICATE);
        } else if (!"all".equalsIgnoreCase(status)) {
            String s = status.toUpperCase();
            if (!STATUSES.contains(s)) {
                throw ApiException.badRequest("Unknown status '" + status + "'.");
            }
            w.append(" AND i.status = :status");
            p.put("status", s);
        }
        if (q.mine()) {
            w.append(" AND i.assignee_person_id = :uid");
            p.put("uid", user.id());
        }
        if (q.pastSla()) {
            w.append(" AND ").append(OPEN_PREDICATE).append(" AND i.sla_due_at < :now");
            p.put("now", Db.ts(clock.instant()));
        }
        if (q.domain() != null && !q.domain().isBlank()) {
            w.append(" AND d.domain_code = :domain");
            p.put("domain", q.domain());
        }
        if (q.severity() != null && !q.severity().isBlank()) {
            w.append(" AND i.severity = :severity");
            p.put("severity", q.severity().toUpperCase());
        }
        return w.toString();
    }

    public Summary summary(CurrentUser user) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        p.put("uid", user.id());
        p.put("now", Db.ts(clock.instant()));
        String base = Visibility.predicate("d") + " AND " + OPEN_PREDICATE;
        long open = repo.count(base, p);
        long mine = repo.count(base + " AND i.assignee_person_id = :uid", p);
        long past = repo.count(base + " AND i.sla_due_at < :now", p);
        return new Summary(open, mine, past);
    }

    public IssueDetail get(CurrentUser user, String id) {
        IssueRow r = requireVisible(user, id);
        return toDetail(r, clock.instant());
    }

    @Transactional
    public Issue create(CurrentUser user, CreateIssue req) {
        String severity = req.severity().toUpperCase();
        if (!SEVERITIES.contains(severity)) {
            throw ApiException.badRequest("Severity must be CRITICAL, MEDIUM or LOW.");
        }
        DatasetRef ds = catalogue.requireVisible(user, req.datasetId());
        IssueRow row = newIssue(ds, req.title(), req.description(), severity, "MANUAL", null, null, user.id());
        return toIssue(repo.find(row.id()).orElseThrow(), clock.instant());
    }

    /** Creates an issue for a failed check, or reuses the open one for the same dataset, rule and severity. */
    @Transactional
    public RaisedIssue raiseFromCheck(CheckIssue c) {
        Instant now = clock.instant();
        var existing = repo.findOpen(c.dataset().id(), c.ruleKey(), c.severity());
        if (existing.isPresent()) {
            IssueRow r = existing.get();
            repo.addEvent(r.id(), now, actor(c.actor()), r.status(), r.status(),
                    "Check failed again (check run " + c.checkRunId() + ")"
                            + (c.resultText() == null ? "" : ": " + c.resultText()));
            return new RaisedIssue(r.id(), false);
        }
        String title = c.ruleName() + " failed" + (c.resultText() == null ? "" : ": " + c.resultText());
        String description = "Raised automatically by check " + c.ruleKey() + " on " + c.dataset().qualifiedName() + ".";
        IssueRow row = newIssue(c.dataset(), title, description, c.severity(), "CHECK", c.checkRunId(), c.ruleKey(),
                actor(c.actor()));
        return new RaisedIssue(row.id(), true);
    }

    private IssueRow newIssue(DatasetRef ds, String title, String description, String severity, String origin,
            Long checkRunId, String ruleKey, String createdBy) {
        Instant now = clock.instant();
        String id = repo.nextId();
        // CRITICAL and MEDIUM are assigned to the owner at once; LOW goes to the owner's backlog (OPEN).
        boolean assign = !"LOW".equals(severity);
        String status = assign ? "ASSIGNED" : "OPEN";
        IssueRow row = new IssueRow(id, truncate(title, 300), description, ds.id(), ds.qualifiedName(), ds.domainCode(),
                severity, status, ds.ownerId(), ds.ownerName(), assign ? ds.ownerId() : null, null, createdBy, now,
                sla.dueAt(now, severity), null, null, origin, checkRunId, ruleKey, null);
        repo.insert(row, now);
        repo.addEvent(id, now, createdBy, null, status, "Created (" + origin.toLowerCase() + ")");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("issueId", id);
        data.put("dataset", ds.qualifiedName());
        data.put("severity", severity);
        data.put("origin", origin);
        events.publish(EventPublisher.TYPE_ISSUE_CREATED, "/issues/" + id, data);
        if ("CRITICAL".equals(severity)) {
            String ref = integration.raiseIncident(new IntegrationGateway.Incident(
                    "[DataTrust] " + id + " " + truncate(title, 120),
                    (description == null ? "" : description + "\n") + "Dataset: " + ds.qualifiedName() + "\nOwner: "
                            + ds.ownerName() + "\nSLA due: " + row.slaDueAt(),
                    severity, ds.qualifiedName(), id, ds.ownerTeam() == null ? ds.ownerName() : ds.ownerTeam()));
            if (ref != null) {
                repo.setServicenowRef(id, ref);
            }
        }
        return row;
    }

    @Transactional
    public Issue update(CurrentUser user, String id, PatchIssue patch) {
        IssueRow r = requireVisible(user, id);
        boolean mayEdit = user.hasAnyRole(Roles.OWNER, Roles.STEWARD, Roles.ENGINEER, Roles.ADMIN)
                || user.id().equals(r.assigneeId()) || user.id().equals(r.ownerId());
        if (!mayEdit) {
            throw ApiException.forbidden("Only owners, stewards, engineers, admins or the assignee can update an issue.");
        }
        Instant now = clock.instant();
        String newStatus = r.status();
        if (patch.status() != null && !patch.status().isBlank()) {
            newStatus = patch.status().toUpperCase();
            if (!STATUSES.contains(newStatus)) {
                throw ApiException.badRequest("Unknown status '" + patch.status() + "'.");
            }
        }
        if ("CLOSED".equals(r.status()) && !"CLOSED".equals(newStatus)) {
            throw ApiException.conflict("Closed issues cannot be reopened.");
        }
        String assignee = r.assigneeId();
        if (patch.assigneeId() != null) {
            if (patch.assigneeId().isBlank()) {
                assignee = null;
            } else {
                assignee = people.find(patch.assigneeId()).map(p -> p.id())
                        .orElseThrow(() -> ApiException.unprocessable("Unknown assignee '" + patch.assigneeId() + "'."));
                if ("OPEN".equals(newStatus) && (patch.status() == null || patch.status().isBlank())) {
                    newStatus = "ASSIGNED";
                }
            }
        }
        String rootCause = patch.rootCause() != null && !patch.rootCause().isBlank() ? patch.rootCause() : r.rootCause();
        boolean resolving = IssueRow.CLOSED.contains(newStatus) && !r.closed();
        if (IssueRow.CLOSED.contains(newStatus) && "CRITICAL".equals(r.severity())
                && (rootCause == null || rootCause.isBlank())) {
            throw ApiException.unprocessable("A root cause is required to resolve a critical issue.");
        }
        Instant resolvedAt = IssueRow.CLOSED.contains(newStatus) ? (r.resolvedAt() != null ? r.resolvedAt() : now) : null;
        repo.update(id, newStatus, assignee, rootCause, resolvedAt, now);
        String note = patch.note();
        if (patch.assigneeId() != null && !java.util.Objects.equals(assignee, r.assigneeId())) {
            String a = assignee == null ? "nobody" : people.displayName(assignee);
            note = (note == null || note.isBlank() ? "" : note + " ") + "(assigned to " + a + ")";
        }
        if (!newStatus.equals(r.status()) || (note != null && !note.isBlank())
                || (patch.rootCause() != null && !patch.rootCause().isBlank())) {
            repo.addEvent(id, now, user.id(), r.status(), newStatus,
                    note != null && !note.isBlank() ? note.trim()
                            : patch.rootCause() != null && !patch.rootCause().isBlank() ? "Root cause: " + patch.rootCause()
                            : null);
        }
        if (resolving) {
            appEvents.publishEvent(new IssueResolvedEvent(id, r.datasetId(), r.severity(), user.id()));
        }
        return toIssue(repo.find(id).orElseThrow(), now);
    }

    /** Open CRITICAL issues of a dataset (certification rule "no open critical issues"). */
    public long openCriticalCount(String datasetId) {
        Map<String, Object> p = Map.of("ds", datasetId);
        return repo.count("i.dataset_id = :ds AND i.severity = 'CRITICAL' AND " + OPEN_PREDICATE, p);
    }

    /** Open CRITICAL issues past SLA among the datasets of a domain the caller can see. */
    public long openCriticalPastSla(CurrentUser user, String domainCode) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        p.put("domain", domainCode);
        p.put("now", Db.ts(clock.instant()));
        return repo.count(Visibility.predicate("d") + " AND d.domain_code = :domain AND i.severity = 'CRITICAL' AND "
                + OPEN_PREDICATE + " AND i.sla_due_at < :now", p);
    }

    private IssueRow requireVisible(CurrentUser user, String id) {
        IssueRow r = repo.find(id).orElseThrow(() -> ApiException.notFound("Issue " + id));
        DatasetRef ds = catalogue.find(r.datasetId()).orElseThrow(() -> ApiException.notFound("Issue " + id));
        if (!catalogue.canSee(user, ds)) {
            throw ApiException.notFound("Issue " + id);
        }
        return r;
    }

    Issue toIssue(IssueRow r, Instant now) {
        var s = sla.describe(r.slaDueAt(), now, r.resolvedAt(), r.closed());
        return new Issue(r.id(), r.title(), r.qualifiedName(), r.datasetId(), r.domainCode(), r.severity(),
                r.ownerName(), r.ownerId(), r.assigneeName(), r.assigneeId(), r.slaDueAt(), s.state(), s.text(),
                r.status(), r.origin(), r.createdAt(), r.servicenowRef());
    }

    private IssueDetail toDetail(IssueRow r, Instant now) {
        var s = sla.describe(r.slaDueAt(), now, r.resolvedAt(), r.closed());
        return new IssueDetail(r.id(), r.title(), r.qualifiedName(), r.datasetId(), r.domainCode(), r.severity(),
                r.ownerName(), r.ownerId(), r.assigneeName(), r.assigneeId(), r.slaDueAt(), s.state(), s.text(),
                r.status(), r.origin(), r.createdAt(), r.servicenowRef(), r.description(), r.rootCause(),
                r.resolvedAt(), r.checkRunId(), repo.history(r.id()));
    }

    private static String actor(String a) {
        return a == null ? "system" : a;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
