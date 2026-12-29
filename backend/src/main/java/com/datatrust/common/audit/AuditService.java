package com.datatrust.common.audit;

import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import java.time.Clock;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Writes audit.audit_log (append-only, enforced by trigger). */
@Service
public class AuditService {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public AuditService(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public void record(String actor, String action, String entity, String entityId, Map<String, ?> detail) {
        jdbc.sql("""
                INSERT INTO audit.audit_log (at, actor, action, entity, entity_id, detail_json)
                VALUES (:at, :actor, :action, :entity, :entityId, :detail)""")
                .param("at", Db.ts(clock.instant()))
                .param("actor", actor == null ? "system" : actor)
                .param("action", action)
                .param("entity", entity)
                .param("entityId", entityId)
                .param("detail", detail == null ? null : json.writeValueAsString(detail))
                .update();
    }

    public PageResult<AuditEntry> page(int page, int size) {
        long total = jdbc.sql("SELECT COUNT(*) FROM audit.audit_log").query(Long.class).single();
        var items = jdbc.sql("""
                SELECT id, at, actor, action, entity, entity_id, detail_json FROM audit.audit_log
                ORDER BY at DESC, id DESC OFFSET :off ROWS FETCH NEXT :size ROWS ONLY""")
                .param("off", page * size).param("size", size)
                .query((rs, i) -> new AuditEntry(rs.getLong("id"), Db.instant(rs, "at"), rs.getString("actor"),
                        rs.getString("action"), rs.getString("entity"), rs.getString("entity_id"),
                        rs.getString("detail_json")))
                .list();
        return new PageResult<>(items, total, page, size);
    }
}
