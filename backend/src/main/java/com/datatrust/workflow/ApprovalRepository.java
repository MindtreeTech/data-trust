package com.datatrust.workflow;

import com.datatrust.common.Db;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ApprovalRepository {

    static final String SELECT = """
            SELECT a.id, a.request_type, a.dataset_id, d.qualified_name, d.domain_code, dm.owner_person_id AS domain_owner,
                   a.requested_by, rq.display_name AS requested_by_name, a.requested_at, a.summary, a.justification,
                   a.detail_json, a.risk, a.status, a.approver_person_id, ap.display_name AS approver_name,
                   a.decided_at, a.decision_reason
            FROM dt.approval_request a
            JOIN dt.dataset_profile d ON d.id = a.dataset_id
            JOIN dt.domain dm ON dm.code = d.domain_code
            JOIN dt.person rq ON rq.id = a.requested_by
            LEFT JOIN dt.person ap ON ap.id = a.approver_person_id
            """;

    static final RowMapper<ApprovalRow> MAPPER = (rs, i) -> new ApprovalRow(rs.getString("id"),
            rs.getString("request_type"), rs.getString("dataset_id"), rs.getString("qualified_name"),
            rs.getString("domain_code"), rs.getString("domain_owner"), rs.getString("requested_by"),
            rs.getString("requested_by_name"), Db.instant(rs, "requested_at"), rs.getString("summary"),
            rs.getString("justification"), rs.getString("detail_json"), rs.getString("risk"), rs.getString("status"),
            rs.getString("approver_person_id"), rs.getString("approver_name"), Db.instant(rs, "decided_at"),
            rs.getString("decision_reason"));

    private final JdbcClient jdbc;

    public ApprovalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String nextId() {
        Integer n = jdbc.sql("SELECT NEXT VALUE FOR dt.approval_seq").query(Integer.class).single();
        return "AR-" + n;
    }

    public Optional<ApprovalRow> find(String id) {
        return jdbc.sql(SELECT + " WHERE a.id = :id").param("id", id).query(MAPPER).optional();
    }

    public List<ApprovalRow> list(String where, Map<String, ?> params) {
        return jdbc.sql(SELECT + " WHERE " + where + " ORDER BY a.requested_at DESC").params(params).query(MAPPER).list();
    }

    public void insert(String id, String type, String datasetId, String requestedBy, Instant at, String summary,
            String justification, String detailJson, String risk) {
        jdbc.sql("""
                INSERT INTO dt.approval_request (id, request_type, dataset_id, requested_by, requested_at, summary,
                  justification, detail_json, risk, status)
                VALUES (:id, :type, :ds, :by, :at, :summary, :just, :detail, :risk, 'PENDING')""")
                .param("id", id).param("type", type).param("ds", datasetId).param("by", requestedBy)
                .param("at", Db.ts(at)).param("summary", summary).param("just", justification)
                .param("detail", detailJson).param("risk", risk).update();
    }

    public void decide(String id, String status, String approverId, Instant at, String reason) {
        jdbc.sql("""
                UPDATE dt.approval_request SET status = :status, approver_person_id = :approver, decided_at = :at,
                  decision_reason = :reason WHERE id = :id""")
                .param("id", id).param("status", status).param("approver", approverId).param("at", Db.ts(at))
                .param("reason", reason).update();
    }

    public void resubmit(String id, String detailJson) {
        jdbc.sql("""
                UPDATE dt.approval_request SET status = 'PENDING', approver_person_id = NULL, decided_at = NULL,
                  decision_reason = NULL, detail_json = COALESCE(:detail, detail_json) WHERE id = :id""")
                .param("id", id).param("detail", detailJson).update();
    }

    public void addEvent(String id, Instant at, String actor, String from, String to, String note) {
        jdbc.sql("""
                INSERT INTO dt.approval_event (approval_id, at, actor, from_status, to_status, note)
                VALUES (:id, :at, :actor, :from, :to, :note)""")
                .param("id", id).param("at", Db.ts(at)).param("actor", actor).param("from", from).param("to", to)
                .param("note", note).update();
    }

    public List<ApprovalDtos.HistoryEntry> history(String id) {
        return jdbc.sql("""
                SELECT e.at, COALESCE(p.display_name, e.actor) AS actor, e.from_status, e.to_status, e.note
                FROM dt.approval_event e LEFT JOIN dt.person p ON p.id = e.actor
                WHERE e.approval_id = :id ORDER BY e.at, e.id""")
                .param("id", id)
                .query((rs, i) -> new ApprovalDtos.HistoryEntry(Db.instant(rs, "at"), rs.getString("actor"),
                        rs.getString("from_status"), rs.getString("to_status"), rs.getString("note")))
                .list();
    }
}
