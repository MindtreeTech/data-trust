package com.datatrust.quality;

import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** {@code dt.check_run} is append-only: this repository only inserts and reads. */
@Repository
public class CheckRunRepository {

    public record NewCheckRun(String runId, long ruleId, String datasetId, Instant startedAt, Instant finishedAt,
            String status, String observedValue, String expectedValue, Long failedRowCount, Long totalRowCount,
            String resultText, double checkScore, Instant sampleExpiresAt) {
    }

    static final String SELECT = """
            SELECT c.id, c.run_id, c.rule_id, r.rule_key, r.version, r.name AS rule_name, r.dimension, r.severity,
                   c.dataset_id, d.qualified_name, c.started_at, c.finished_at, c.status, c.observed_value,
                   c.expected_value, c.failed_row_count, c.total_row_count, c.result_text, c.check_score,
                   CASE WHEN s.check_run_id IS NULL THEN 0 ELSE 1 END AS has_sample
            FROM dt.check_run c
            JOIN dt.quality_rule r ON r.id = c.rule_id
            JOIN dt.dataset_profile d ON d.id = c.dataset_id
            LEFT JOIN dt.check_run_sample s ON s.check_run_id = c.id
            """;

    static final RowMapper<CheckRun> MAPPER = (rs, i) -> new CheckRun(rs.getLong("id"), rs.getString("run_id"),
            rs.getLong("rule_id"), rs.getString("rule_key"), rs.getInt("version"), rs.getString("rule_name"),
            rs.getString("dimension"), rs.getString("severity"), rs.getString("dataset_id"),
            rs.getString("qualified_name"), Db.instant(rs, "started_at"), Db.instant(rs, "finished_at"),
            rs.getString("status"), rs.getString("observed_value"), rs.getString("expected_value"),
            Db.lng(rs, "failed_row_count"), Db.lng(rs, "total_row_count"), rs.getString("result_text"),
            rs.getBigDecimal("check_score").doubleValue(), rs.getInt("has_sample") == 1);

    private final JdbcClient jdbc;

    public CheckRunRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(NewCheckRun r) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO dt.check_run (run_id, rule_id, dataset_id, started_at, finished_at, status, observed_value,
                  expected_value, failed_row_count, total_row_count, result_text, check_score, sample_expires_at)
                VALUES (:runId, :ruleId, :datasetId, :startedAt, :finishedAt, :status, :observed, :expected, :failed,
                  :total, :resultText, :score, :sampleExpires)""")
                .param("runId", r.runId()).param("ruleId", r.ruleId()).param("datasetId", r.datasetId())
                .param("startedAt", Db.ts(r.startedAt())).param("finishedAt", Db.ts(r.finishedAt()))
                .param("status", r.status()).param("observed", truncate(r.observedValue(), 400))
                .param("expected", truncate(r.expectedValue(), 400)).param("failed", r.failedRowCount())
                .param("total", r.totalRowCount()).param("resultText", truncate(r.resultText(), 1000))
                .param("score", java.math.BigDecimal.valueOf(r.checkScore()))
                .param("sampleExpires", Db.ts(r.sampleExpiresAt()))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public void insertSample(long checkRunId, String sampleJson, Instant expiresAt) {
        jdbc.sql("INSERT INTO dt.check_run_sample (check_run_id, sample_json, expires_at) VALUES (:id, :json, :exp)")
                .param("id", checkRunId).param("json", sampleJson).param("exp", Db.ts(expiresAt)).update();
    }

    /** Runs of active rules for a dataset in [from, to). */
    public List<Scoring.RuleRun> activeRuleRuns(String datasetId, Instant from, Instant to) {
        return jdbc.sql("""
                SELECT c.id, c.rule_id, r.dimension, c.check_score, c.status, c.finished_at
                FROM dt.check_run c JOIN dt.quality_rule r ON r.id = c.rule_id AND r.active = 1
                WHERE c.dataset_id = :id AND c.finished_at >= :from AND c.finished_at < :to""")
                .param("id", datasetId).param("from", Db.ts(from)).param("to", Db.ts(to))
                .query((rs, i) -> new Scoring.RuleRun(rs.getLong("rule_id"), Dimension.valueOf(rs.getString("dimension")),
                        rs.getBigDecimal("check_score").doubleValue(), rs.getString("status"),
                        Db.instant(rs, "finished_at"), rs.getLong("id")))
                .list();
    }

    public PageResult<CheckRun> page(String where, Map<String, Object> params, int page, int size) {
        long total = jdbc.sql("SELECT COUNT(*) FROM dt.check_run c JOIN dt.quality_rule r ON r.id = c.rule_id "
                + "JOIN dt.dataset_profile d ON d.id = c.dataset_id WHERE " + where)
                .params(params).query(Long.class).single();
        List<CheckRun> items = jdbc.sql(SELECT + " WHERE " + where
                        + " ORDER BY c.finished_at DESC, c.id DESC OFFSET :off ROWS FETCH NEXT :size ROWS ONLY")
                .params(params).param("off", page * size).param("size", size)
                .query(MAPPER).list();
        return new PageResult<>(items, total, page, size);
    }

    public int purgeSamples(Instant now) {
        return jdbc.sql("DELETE FROM dt.check_run_sample WHERE expires_at < :now").param("now", Db.ts(now)).update();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
