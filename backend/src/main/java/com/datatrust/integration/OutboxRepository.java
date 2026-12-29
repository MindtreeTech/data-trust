package com.datatrust.integration;

import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {

    private static final RowMapper<OutboxEvent> MAPPER = (rs, i) -> new OutboxEvent(rs.getString("id"),
            rs.getString("type"), rs.getString("subject"), rs.getString("data_json"), Db.instant(rs, "created_at"),
            rs.getString("status"), Db.instant(rs, "sent_at"), rs.getInt("attempts"));

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String id, String type, String subject, String dataJson, Instant at, String status) {
        jdbc.sql("""
                INSERT INTO dt.outbox_event (id, type, subject, data_json, created_at, status, sent_at)
                VALUES (:id, :type, :subject, :data, :at, :status, :sentAt)""")
                .param("id", id).param("type", type).param("subject", subject).param("data", dataJson)
                .param("at", Db.ts(at)).param("status", status)
                .param("sentAt", "SENT".equals(status) ? Db.ts(at) : null)
                .update();
    }

    public List<OutboxEvent> pending(int limit) {
        return jdbc.sql("SELECT TOP (:limit) * FROM dt.outbox_event WHERE status = 'PENDING' ORDER BY created_at")
                .param("limit", limit).query(MAPPER).list();
    }

    public void markSent(String id, Instant at) {
        jdbc.sql("UPDATE dt.outbox_event SET status = 'SENT', sent_at = :at, attempts = attempts + 1 WHERE id = :id")
                .param("id", id).param("at", Db.ts(at)).update();
    }

    public void markAttemptFailed(String id, int maxAttempts) {
        jdbc.sql("""
                UPDATE dt.outbox_event SET attempts = attempts + 1,
                  status = CASE WHEN attempts + 1 >= :max THEN 'FAILED' ELSE 'PENDING' END
                WHERE id = :id""")
                .param("id", id).param("max", maxAttempts).update();
    }

    public PageResult<OutboxEvent> page(String type, int page, int size) {
        String where = type == null || type.isBlank() ? "" : " WHERE type = :type";
        long total = jdbc.sql("SELECT COUNT(*) FROM dt.outbox_event" + where)
                .params(type == null ? java.util.Map.of() : java.util.Map.of("type", type))
                .query(Long.class).single();
        var spec = jdbc.sql("SELECT * FROM dt.outbox_event" + where
                + " ORDER BY created_at DESC OFFSET :off ROWS FETCH NEXT :size ROWS ONLY")
                .param("off", page * size).param("size", size);
        if (!where.isEmpty()) {
            spec = spec.param("type", type);
        }
        return new PageResult<>(spec.query(MAPPER).list(), total, page, size);
    }
}
