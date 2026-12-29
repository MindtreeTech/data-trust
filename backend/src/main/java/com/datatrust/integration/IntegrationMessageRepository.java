package com.datatrust.integration;

import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import java.time.Instant;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class IntegrationMessageRepository {

    private static final RowMapper<IntegrationMessage> MAPPER = (rs, i) -> new IntegrationMessage(rs.getLong("id"),
            rs.getString("channel"), rs.getString("subject"), rs.getString("payload_json"), rs.getString("status"),
            rs.getString("external_ref"), rs.getString("error"), Db.instant(rs, "created_at"));

    private final JdbcClient jdbc;

    public IntegrationMessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String channel, String subject, String payloadJson, String status, Instant at) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO dt.integration_message (channel, subject, payload_json, status, created_at)
                VALUES (:channel, :subject, :payload, :status, :at)""")
                .param("channel", channel).param("subject", truncate(subject, 400)).param("payload", payloadJson)
                .param("status", status).param("at", Db.ts(at))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public void complete(long id, String status, String externalRef, String error) {
        jdbc.sql("UPDATE dt.integration_message SET status = :status, external_ref = :ref, error = :error WHERE id = :id")
                .param("id", id).param("status", status).param("ref", externalRef).param("error", truncate(error, 1000))
                .update();
    }

    public boolean existsSince(String channel, String subject, Instant since) {
        Integer n = jdbc.sql("""
                SELECT COUNT(*) FROM dt.integration_message
                WHERE channel = :channel AND subject = :subject AND created_at >= :since""")
                .param("channel", channel).param("subject", truncate(subject, 400)).param("since", Db.ts(since))
                .query(Integer.class).single();
        return n != null && n > 0;
    }

    public PageResult<IntegrationMessage> page(String channel, int page, int size) {
        boolean filter = channel != null && !channel.isBlank();
        String where = filter ? " WHERE channel = :channel" : "";
        Map<String, Object> p = filter ? Map.of("channel", channel.toUpperCase()) : Map.of();
        long total = jdbc.sql("SELECT COUNT(*) FROM dt.integration_message" + where).params(p).query(Long.class).single();
        var items = jdbc.sql("SELECT * FROM dt.integration_message" + where
                        + " ORDER BY created_at DESC, id DESC OFFSET :off ROWS FETCH NEXT :size ROWS ONLY")
                .params(p).param("off", page * size).param("size", size)
                .query(MAPPER).list();
        return new PageResult<>(items, total, page, size);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
