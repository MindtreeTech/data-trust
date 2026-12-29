package com.datatrust.issues;

import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IssueRepository {

    static final String FROM = """
             FROM dt.data_issue i
             JOIN dt.dataset_profile d ON d.id = i.dataset_id
             JOIN dt.person o ON o.id = i.owner_person_id
             LEFT JOIN dt.person a ON a.id = i.assignee_person_id
            """;

    static final String SELECT = """
            SELECT i.id, i.title, i.description, i.dataset_id, d.qualified_name, d.domain_code, i.severity, i.status,
                   i.owner_person_id, o.display_name AS owner_name, i.assignee_person_id, a.display_name AS assignee_name,
                   i.created_by, i.created_at, i.sla_due_at, i.resolved_at, i.root_cause, i.origin, i.check_run_id,
                   i.rule_key, i.servicenow_ref
            """ + FROM;

    static final String ORDER = " ORDER BY CASE i.severity WHEN 'CRITICAL' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, "
            + "i.sla_due_at, i.id";

    static final RowMapper<IssueRow> MAPPER = (rs, n) -> new IssueRow(rs.getString("id"), rs.getString("title"),
            rs.getString("description"), rs.getString("dataset_id"), rs.getString("qualified_name"),
            rs.getString("domain_code"), rs.getString("severity"), rs.getString("status"),
            rs.getString("owner_person_id"), rs.getString("owner_name"), rs.getString("assignee_person_id"),
            rs.getString("assignee_name"), rs.getString("created_by"), Db.instant(rs, "created_at"),
            Db.instant(rs, "sla_due_at"), Db.instant(rs, "resolved_at"), rs.getString("root_cause"),
            rs.getString("origin"), Db.lng(rs, "check_run_id"), rs.getString("rule_key"),
            rs.getString("servicenow_ref"));

    private final JdbcClient jdbc;

    public IssueRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String nextId() {
        Integer n = jdbc.sql("SELECT NEXT VALUE FOR dt.issue_seq").query(Integer.class).single();
        return "DQ-" + n;
    }

    public Optional<IssueRow> find(String id) {
        return jdbc.sql(SELECT + " WHERE i.id = :id").param("id", id).query(MAPPER).optional();
    }

    public Optional<IssueRow> findOpen(String datasetId, String ruleKey, String severity) {
        return jdbc.sql(SELECT + " WHERE i.dataset_id = :ds AND i.rule_key = :rk AND i.severity = :sev"
                        + " AND i.status NOT IN ('RESOLVED','CLOSED') ORDER BY i.created_at DESC")
                .param("ds", datasetId).param("rk", ruleKey).param("sev", severity).query(MAPPER).list().stream().findFirst();
    }

    public PageResult<IssueRow> page(String where, Map<String, Object> params, int page, int size) {
        long total = count(where, params);
        List<IssueRow> items = jdbc.sql(SELECT + " WHERE " + where + ORDER + " OFFSET :off ROWS FETCH NEXT :size ROWS ONLY")
                .params(params).param("off", page * size).param("size", size).query(MAPPER).list();
        return new PageResult<>(items, total, page, size);
    }

    public long count(String where, Map<String, Object> params) {
        return jdbc.sql("SELECT COUNT(*) " + FROM + " WHERE " + where).params(params).query(Long.class).single();
    }

    public void insert(IssueRow r, Instant now) {
        jdbc.sql("""
                INSERT INTO dt.data_issue (id, title, description, dataset_id, severity, status, owner_person_id,
                  assignee_person_id, created_by, created_at, updated_at, sla_due_at, origin, check_run_id, rule_key,
                  servicenow_ref)
                VALUES (:id, :title, :description, :datasetId, :severity, :status, :owner, :assignee, :createdBy,
                  :createdAt, :now, :due, :origin, :checkRunId, :ruleKey, :snRef)""")
                .param("id", r.id()).param("title", r.title()).param("description", r.description())
                .param("datasetId", r.datasetId()).param("severity", r.severity()).param("status", r.status())
                .param("owner", r.ownerId()).param("assignee", r.assigneeId()).param("createdBy", r.createdBy())
                .param("createdAt", Db.ts(r.createdAt())).param("now", Db.ts(now)).param("due", Db.ts(r.slaDueAt()))
                .param("origin", r.origin()).param("checkRunId", r.checkRunId()).param("ruleKey", r.ruleKey())
                .param("snRef", r.servicenowRef())
                .update();
    }

    public void update(String id, String status, String assigneeId, String rootCause, Instant resolvedAt, Instant now) {
        jdbc.sql("""
                UPDATE dt.data_issue SET status = :status, assignee_person_id = :assignee, root_cause = :rootCause,
                  resolved_at = :resolvedAt, updated_at = :now WHERE id = :id""")
                .param("id", id).param("status", status).param("assignee", assigneeId).param("rootCause", rootCause)
                .param("resolvedAt", Db.ts(resolvedAt)).param("now", Db.ts(now)).update();
    }

    public void setServicenowRef(String id, String ref) {
        jdbc.sql("UPDATE dt.data_issue SET servicenow_ref = :ref WHERE id = :id").param("id", id).param("ref", ref).update();
    }

    public void addEvent(String issueId, Instant at, String actor, String from, String to, String note) {
        jdbc.sql("""
                INSERT INTO dt.issue_event (issue_id, at, actor, from_status, to_status, note)
                VALUES (:id, :at, :actor, :from, :to, :note)""")
                .param("id", issueId).param("at", Db.ts(at)).param("actor", actor).param("from", from)
                .param("to", to).param("note", note).update();
    }

    public List<IssueDtos.HistoryEntry> history(String issueId) {
        return jdbc.sql("""
                SELECT e.at, COALESCE(p.display_name, e.actor) AS actor, e.from_status, e.to_status, e.note
                FROM dt.issue_event e LEFT JOIN dt.person p ON p.id = e.actor
                WHERE e.issue_id = :id ORDER BY e.at, e.id""")
                .param("id", issueId)
                .query((rs, n) -> new IssueDtos.HistoryEntry(Db.instant(rs, "at"), rs.getString("actor"),
                        rs.getString("from_status"), rs.getString("to_status"), rs.getString("note")))
                .list();
    }
}
