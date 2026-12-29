package com.datatrust.catalogue;

import com.datatrust.catalogue.CatalogueDtos.Column;
import com.datatrust.catalogue.CatalogueDtos.DatasetDetail;
import com.datatrust.catalogue.CatalogueDtos.DatasetLink;
import com.datatrust.catalogue.CatalogueDtos.DomainInfo;
import com.datatrust.catalogue.CatalogueDtos.GlossaryEntry;
import com.datatrust.common.ApiException;
import com.datatrust.common.Db;
import com.datatrust.common.audit.AuditService;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Visibility;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public API of the catalogue module (FR-1, FR-2). */
@Service
public class CatalogueService {

    private static final Set<String> SENSITIVE = Set.of("CONFIDENTIAL", "RESTRICTED");

    private final DatasetRepository repo;
    private final AuditService audit;
    private final Clock clock;

    public CatalogueService(DatasetRepository repo, AuditService audit, Clock clock) {
        this.repo = repo;
        this.audit = audit;
        this.clock = clock;
    }

    /** Lookup without visibility checks, for internal use by other modules. */
    public Optional<DatasetRef> find(String idOrQualifiedName) {
        if (idOrQualifiedName == null || idOrQualifiedName.isBlank()) {
            return Optional.empty();
        }
        return repo.findByIdOrQualifiedName(idOrQualifiedName);
    }

    public DatasetRef require(String idOrQualifiedName) {
        return find(idOrQualifiedName).orElseThrow(() -> ApiException.notFound("Dataset " + idOrQualifiedName));
    }

    public boolean canSee(CurrentUser user, DatasetRef d) {
        return Visibility.canSee(user, d.domainCode(), d.classification(), d.ownerId(), d.domainOwnerId());
    }

    /** Dataset the caller may see; 404 (not 403) otherwise, so hidden datasets are not disclosed. */
    public DatasetRef requireVisible(CurrentUser user, String idOrQualifiedName) {
        DatasetRef d = require(idOrQualifiedName);
        if (!canSee(user, d)) {
            throw ApiException.notFound("Dataset " + idOrQualifiedName);
        }
        return d;
    }

    public DatasetSummary summary(DatasetRef d) {
        return CatalogueMapper.summary(d, clock);
    }

    public DatasetDetail detail(CurrentUser user, String idOrQualifiedName) {
        DatasetRef d = requireVisible(user, idOrQualifiedName);
        List<Column> columns = repo.columns(d.id());
        List<String> sensitive = columns.stream()
                .filter(c -> c.personal() || SENSITIVE.contains(c.classification()))
                .map(Column::name).toList();
        if ("RESTRICTED".equals(d.classification())) {
            audit.record(user.id(), "READ_RESTRICTED", "dataset", d.id(), Map.of("qualifiedName", d.qualifiedName()));
        }
        DatasetSummary s = summary(d);
        return new DatasetDetail(s.id(), s.qualifiedName(), s.name(), s.description(), s.domain(), s.domainName(),
                s.owner(), s.source(), s.layer(), s.qualityScore(), s.certification(), s.freshnessHours(),
                s.lastLoadAt(), d.stewardName(), d.classification(), d.rowCount(), sensitive, d.certifiedAt(),
                d.certificationExpiresAt(), d.freshnessSlaHours(), d.assetType(), columns,
                repo.termsForDataset(d.id()), repo.activeRuleCount(d.id()));
    }

    public List<String> personalColumns(String datasetId) {
        return repo.personalColumns(datasetId);
    }

    public List<DatasetRef> visibleInDomain(CurrentUser user, String domainCode) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        p.put("domain", domainCode);
        return repo.findWhere("d.domain_code = :domain AND " + Visibility.predicate("d"), p);
    }

    public List<DatasetRef> all() {
        return repo.findAll();
    }

    public List<DatasetRef> certifiedExpiringBefore(Instant at) {
        return repo.findWhere("d.certification_status = 'CERTIFIED' AND d.certification_expires_at < :at",
                Map.of("at", Db.ts(at)));
    }

    @Transactional
    public void certify(String datasetId, String certifiedBy, Instant at, Instant expiresAt) {
        repo.updateCertification(datasetId, "CERTIFIED", at, certifiedBy, expiresAt, clock.instant());
    }

    @Transactional
    public void setCertificationStatus(String datasetId, String status) {
        repo.updateCertificationStatus(datasetId, status, clock.instant());
    }

    @Transactional
    public int applyCatalogAssets(List<CatalogSource.CatalogAsset> assets) {
        int updated = 0;
        Instant now = clock.instant();
        for (CatalogSource.CatalogAsset a : assets) {
            updated += repo.applyCatalogMetadata(a.qualifiedName(), a.guid(), a.description(), a.rowCount(),
                    a.lastLoadAt(), now);
        }
        return updated;
    }

    public List<GlossaryEntry> glossary(CurrentUser user, String q) {
        String where = q == null || q.isBlank() ? "" : " WHERE t.term LIKE :like OR t.definition LIKE :like";
        var spec = repo.jdbc().sql("""
                SELECT t.id, t.term, t.definition, t.domain_code, p.display_name AS steward
                FROM dt.glossary_term t LEFT JOIN dt.person p ON p.id = t.steward_person_id""" + where + " ORDER BY t.term");
        if (!where.isEmpty()) {
            spec = spec.param("like", "%" + SqlSearchService.escapeLike(q.trim()) + "%");
        }
        record Row(String id, String term, String definition, String domain, String steward) {
        }
        List<Row> rows = spec.query((rs, i) -> new Row(rs.getString("id"), rs.getString("term"),
                rs.getString("definition"), rs.getString("domain_code"), rs.getString("steward"))).list();
        Map<String, Object> vp = new HashMap<>(Visibility.params(user));
        Map<String, List<DatasetLink>> links = new HashMap<>();
        repo.jdbc().sql("SELECT gd.term_id, d.id, d.qualified_name FROM dt.glossary_term_dataset gd "
                        + "JOIN dt.dataset_profile d ON d.id = gd.dataset_id WHERE " + Visibility.predicate("d")
                        + " ORDER BY d.qualified_name")
                .params(vp)
                .query((rs, i) -> Map.entry(rs.getString("term_id"),
                        new DatasetLink(rs.getString("id"), rs.getString("qualified_name"))))
                .list()
                .forEach(e -> links.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return rows.stream().map(r -> new GlossaryEntry(r.id(), r.term(), r.definition(), r.domain(), r.steward(),
                links.getOrDefault(r.id(), List.of()))).toList();
    }

    public List<DomainInfo> domains() {
        return repo.jdbc().sql("""
                SELECT dm.code, dm.name, dm.score_target,
                       (SELECT COUNT(*) FROM dt.dataset_profile d WHERE d.domain_code = dm.code) AS dataset_count,
                       (SELECT AVG(CAST(ls.overall AS FLOAT)) FROM dt.dataset_profile d
                          CROSS APPLY (SELECT TOP 1 q.overall FROM dt.quality_score q
                                       WHERE q.dataset_id = d.id AND q.overall IS NOT NULL
                                       ORDER BY q.score_date DESC) ls
                         WHERE d.domain_code = dm.code) AS score
                FROM dt.domain dm ORDER BY dm.code""")
                .query((rs, i) -> {
                    double score = rs.getDouble("score");
                    Double s = rs.wasNull() ? null : Db.round1(score);
                    return new DomainInfo(rs.getString("code"), rs.getString("name"), rs.getLong("dataset_count"), s,
                            Db.dbl(rs, "score_target"));
                })
                .list();
    }

    public Optional<DomainInfo> domain(String code) {
        return domains().stream().filter(d -> d.code().equalsIgnoreCase(code)).findFirst();
    }
}
