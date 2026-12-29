package com.datatrust.quality;

import com.datatrust.common.Db;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class RuleRepository {

    static final String SELECT = """
            SELECT r.id, r.rule_key, r.version, r.dataset_id, d.qualified_name, r.name, r.dimension, r.severity,
                   r.expectation_type, r.config_json, r.git_path, r.git_commit, r.reviewed_by, r.active,
                   r.blocks_publication, lr.status AS last_status, lr.finished_at AS last_run_at
            FROM dt.quality_rule r
            JOIN dt.dataset_profile d ON d.id = r.dataset_id
            OUTER APPLY (SELECT TOP 1 c.status, c.finished_at FROM dt.check_run c
                         WHERE c.rule_id = r.id ORDER BY c.finished_at DESC, c.id DESC) lr
            """;

    static final RowMapper<QualityRule> MAPPER = (rs, i) -> new QualityRule(rs.getLong("id"), rs.getString("rule_key"),
            rs.getInt("version"), rs.getString("dataset_id"), rs.getString("qualified_name"), rs.getString("name"),
            Dimension.valueOf(rs.getString("dimension")), rs.getString("severity"), rs.getString("expectation_type"),
            rs.getString("config_json"), rs.getString("git_path"), rs.getString("git_commit"),
            rs.getString("reviewed_by"), rs.getBoolean("active"), rs.getBoolean("blocks_publication"),
            rs.getString("last_status"), Db.instant(rs, "last_run_at"));

    private final JdbcClient jdbc;

    public RuleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<QualityRule> findActive(String ruleKey) {
        return jdbc.sql(SELECT + " WHERE r.rule_key = :key AND r.active = 1").param("key", ruleKey).query(MAPPER).optional();
    }

    public Optional<QualityRule> findVersion(String ruleKey, int version) {
        return jdbc.sql(SELECT + " WHERE r.rule_key = :key AND r.version = :v")
                .param("key", ruleKey).param("v", version).query(MAPPER).optional();
    }

    public int maxVersion(String ruleKey) {
        Integer v = jdbc.sql("SELECT MAX(version) FROM dt.quality_rule WHERE rule_key = :key")
                .param("key", ruleKey).query(Integer.class).optional().orElse(null);
        return v == null ? 0 : v;
    }

    public List<QualityRule> activeForDataset(String datasetId) {
        return jdbc.sql(SELECT + " WHERE r.dataset_id = :id AND r.active = 1 ORDER BY r.rule_key")
                .param("id", datasetId).query(MAPPER).list();
    }

    public List<QualityRule> list(String where, Map<String, ?> params) {
        return jdbc.sql(SELECT + " WHERE " + where + " ORDER BY d.qualified_name, r.rule_key, r.version DESC")
                .params(params).query(MAPPER).list();
    }

    public long insert(String ruleKey, int version, String datasetId, String name, String dimension, String severity,
            String expectationType, String configJson, String gitPath, String gitCommit, String reviewedBy,
            boolean blocksPublication) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO dt.quality_rule (rule_key, version, dataset_id, name, dimension, severity, expectation_type,
                  config_json, git_path, git_commit, reviewed_by, active, blocks_publication)
                VALUES (:key, :version, :datasetId, :name, :dimension, :severity, :expectation, :config, :gitPath,
                  :gitCommit, :reviewedBy, 1, :blocks)""")
                .param("key", ruleKey).param("version", version).param("datasetId", datasetId).param("name", name)
                .param("dimension", dimension).param("severity", severity).param("expectation", expectationType)
                .param("config", configJson).param("gitPath", gitPath).param("gitCommit", gitCommit)
                .param("reviewedBy", reviewedBy).param("blocks", blocksPublication)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    public void deactivate(long id) {
        jdbc.sql("UPDATE dt.quality_rule SET active = 0 WHERE id = :id").param("id", id).update();
    }

    public void updateMetadata(long id, String name, String gitPath, String gitCommit, String reviewedBy,
            boolean blocksPublication) {
        jdbc.sql("""
                UPDATE dt.quality_rule SET name = :name, git_path = :gitPath, git_commit = :gitCommit,
                  reviewed_by = :reviewedBy, blocks_publication = :blocks WHERE id = :id""")
                .param("id", id).param("name", name).param("gitPath", gitPath).param("gitCommit", gitCommit)
                .param("reviewedBy", reviewedBy).param("blocks", blocksPublication).update();
    }
}
