package com.datatrust.catalogue;

import com.datatrust.common.Db;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Catalogue persistence. The latest quality score and active-rule counts are joined in as a read model
 * (the quality module owns those tables and writes them).
 */
@Repository
public class DatasetRepository {

    static final String BASE_FROM = """
             FROM dt.dataset_profile d
             JOIN dt.domain dm ON dm.code = d.domain_code
             JOIN dt.person o ON o.id = d.owner_person_id
             JOIN dt.person s ON s.id = d.steward_person_id
             OUTER APPLY (SELECT TOP 1 q.overall FROM dt.quality_score q
                          WHERE q.dataset_id = d.id ORDER BY q.score_date DESC) qs
            """;

    static final String BASE_SELECT = """
            SELECT d.id, d.qualified_name, d.name, d.description, d.domain_code, dm.name AS domain_name,
                   dm.owner_person_id AS domain_owner_id, d.owner_person_id, o.display_name AS owner_name,
                   d.owner_team, d.steward_person_id, s.display_name AS steward_name, d.classification,
                   d.certification_status, d.certified_at, d.certification_expires_at, d.freshness_sla_hours,
                   d.last_load_at, d.source_system, d.layer, d.asset_type, d.row_count, qs.overall AS quality_score
            """ + BASE_FROM;

    static final RowMapper<DatasetRef> REF = (rs, i) -> new DatasetRef(rs.getString("id"),
            rs.getString("qualified_name"), rs.getString("name"), rs.getString("description"),
            rs.getString("domain_code"), rs.getString("domain_name"), rs.getString("domain_owner_id"),
            rs.getString("owner_person_id"), rs.getString("owner_name"), rs.getString("owner_team"),
            rs.getString("steward_person_id"), rs.getString("steward_name"), rs.getString("classification"),
            rs.getString("certification_status"), Db.instant(rs, "certified_at"),
            Db.instant(rs, "certification_expires_at"), Db.integer(rs, "freshness_sla_hours"),
            Db.instant(rs, "last_load_at"), rs.getString("source_system"), rs.getString("layer"),
            rs.getString("asset_type"), Db.lng(rs, "row_count"), Db.dbl(rs, "quality_score"));

    private final JdbcClient jdbc;

    public DatasetRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public JdbcClient jdbc() {
        return jdbc;
    }

    public Optional<DatasetRef> findByIdOrQualifiedName(String idOrName) {
        return jdbc.sql(BASE_SELECT + " WHERE d.id = :key OR d.qualified_name = :key")
                .param("key", idOrName).query(REF).optional();
    }

    public List<DatasetRef> findAll() {
        return jdbc.sql(BASE_SELECT + " ORDER BY d.qualified_name").query(REF).list();
    }

    public List<DatasetRef> findWhere(String where, Map<String, ?> params) {
        return jdbc.sql(BASE_SELECT + " WHERE " + where + " ORDER BY d.qualified_name").params(params).query(REF).list();
    }

    public List<CatalogueDtos.Column> columns(String datasetId) {
        return jdbc.sql("""
                SELECT name, data_type, description, classification, is_personal
                FROM dt.dataset_column WHERE dataset_id = :id ORDER BY ordinal, name""")
                .param("id", datasetId)
                .query((rs, i) -> new CatalogueDtos.Column(rs.getString("name"), rs.getString("data_type"),
                        rs.getString("description"), rs.getString("classification"), rs.getBoolean("is_personal")))
                .list();
    }

    public List<CatalogueDtos.Term> termsForDataset(String datasetId) {
        return jdbc.sql("""
                SELECT t.id, t.term, t.definition FROM dt.glossary_term t
                JOIN dt.glossary_term_dataset gd ON gd.term_id = t.id
                WHERE gd.dataset_id = :id ORDER BY t.term""")
                .param("id", datasetId)
                .query((rs, i) -> new CatalogueDtos.Term(rs.getString("id"), rs.getString("term"), rs.getString("definition")))
                .list();
    }

    public int activeRuleCount(String datasetId) {
        return jdbc.sql("SELECT COUNT(*) FROM dt.quality_rule WHERE dataset_id = :id AND active = 1")
                .param("id", datasetId).query(Integer.class).single();
    }

    public void updateCertification(String datasetId, String status, Instant certifiedAt, String certifiedBy,
            Instant expiresAt, Instant now) {
        jdbc.sql("""
                UPDATE dt.dataset_profile SET certification_status = :status, certified_at = :certifiedAt,
                  certified_by = :certifiedBy, certification_expires_at = :expiresAt, updated_at = :now
                WHERE id = :id""")
                .param("id", datasetId).param("status", status).param("certifiedAt", Db.ts(certifiedAt))
                .param("certifiedBy", certifiedBy).param("expiresAt", Db.ts(expiresAt)).param("now", Db.ts(now))
                .update();
    }

    public void updateCertificationStatus(String datasetId, String status, Instant now) {
        jdbc.sql("UPDATE dt.dataset_profile SET certification_status = :status, updated_at = :now WHERE id = :id")
                .param("id", datasetId).param("status", status).param("now", Db.ts(now)).update();
    }

    /** Applies metadata from Purview to an existing dataset (matched by qualified name). */
    public int applyCatalogMetadata(String qualifiedName, String purviewGuid, String description, Long rowCount,
            Instant lastLoadAt, Instant now) {
        return jdbc.sql("""
                UPDATE dt.dataset_profile SET purview_guid = :guid,
                  description = COALESCE(:description, description),
                  row_count = COALESCE(:rowCount, row_count),
                  last_load_at = COALESCE(:lastLoadAt, last_load_at),
                  updated_at = :now
                WHERE qualified_name = :qn""")
                .param("qn", qualifiedName).param("guid", purviewGuid).param("description", description)
                .param("rowCount", rowCount).param("lastLoadAt", Db.ts(lastLoadAt)).param("now", Db.ts(now))
                .update();
    }

    public List<String> personalColumns(String datasetId) {
        return jdbc.sql("SELECT name FROM dt.dataset_column WHERE dataset_id = :id AND is_personal = 1")
                .param("id", datasetId).query(String.class).list();
    }
}
