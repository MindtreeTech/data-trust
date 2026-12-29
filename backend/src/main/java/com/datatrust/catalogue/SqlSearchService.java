package com.datatrust.catalogue;

import com.datatrust.catalogue.CatalogueDtos.Facet;
import com.datatrust.catalogue.CatalogueDtos.Owner;
import com.datatrust.catalogue.CatalogueDtos.SearchQuery;
import com.datatrust.catalogue.CatalogueDtos.SearchResponse;
import com.datatrust.catalogue.CatalogueDtos.Term;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Visibility;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Local search over {@code dt.dataset_profile} (+ columns, owners, glossary terms). Matches qualified name, name,
 * description, column names, owner and glossary terms. Facets are computed from data, over the visible datasets
 * that match {@code q} (facet filters are not applied to the facet counts, so users can widen a filter).
 */
@Service
@ConditionalOnProperty(name = "dt.catalogue.search-mode", havingValue = "sql", matchIfMissing = true)
public class SqlSearchService implements SearchService {

    private final DatasetRepository repo;
    private final JdbcClient jdbc;
    private final Clock clock;

    public SqlSearchService(DatasetRepository repo, Clock clock) {
        this.repo = repo;
        this.jdbc = repo.jdbc();
        this.clock = clock;
    }

    @Override
    public SearchResponse search(CurrentUser user, SearchQuery query) {
        Map<String, Object> params = new HashMap<>(Visibility.params(user));
        String q = query.q() == null ? "" : query.q().trim();
        StringBuilder base = new StringBuilder(Visibility.predicate("d"));
        if (!q.isEmpty()) {
            params.put("like", "%" + escapeLike(q) + "%");
            base.append(" ").append("""
                     AND (d.qualified_name LIKE :like ESCAPE '\\' OR d.name LIKE :like ESCAPE '\\'
                      OR d.description LIKE :like ESCAPE '\\' OR o.display_name LIKE :like ESCAPE '\\'
                      OR d.owner_team LIKE :like ESCAPE '\\'
                      OR EXISTS (SELECT 1 FROM dt.dataset_column c WHERE c.dataset_id = d.id AND c.name LIKE :like ESCAPE '\\')
                      OR EXISTS (SELECT 1 FROM dt.glossary_term_dataset gd JOIN dt.glossary_term t ON t.id = gd.term_id
                                 WHERE gd.dataset_id = d.id AND t.term LIKE :like ESCAPE '\\'))""");
        }
        StringBuilder filtered = new StringBuilder(base);
        if (notBlank(query.domain())) {
            filtered.append(" AND d.domain_code = :domain");
            params.put("domain", query.domain());
        }
        if (notBlank(query.certification())) {
            filtered.append(" AND d.certification_status = :cert");
            params.put("cert", query.certification().toUpperCase());
        }
        if (notBlank(query.source())) {
            filtered.append(" AND d.source_system = :source");
            params.put("source", query.source());
        }
        long total = jdbc.sql("SELECT COUNT(*) " + DatasetRepository.BASE_FROM + " WHERE " + filtered)
                .params(params).query(Long.class).single();
        params.put("qExact", q);
        params.put("off", query.page() * query.size());
        params.put("size", query.size());
        List<DatasetSummary> items = jdbc.sql(DatasetRepository.BASE_SELECT + " WHERE " + filtered + " " + """
                 ORDER BY CASE WHEN d.qualified_name = :qExact OR d.name = :qExact THEN 0 ELSE 1 END,
                   CASE d.certification_status WHEN 'CERTIFIED' THEN 0 WHEN 'IN_REVIEW' THEN 1 ELSE 2 END,
                   qs.overall DESC, d.qualified_name
                 OFFSET :off ROWS FETCH NEXT :size ROWS ONLY""")
                .params(params).query(DatasetRepository.REF).list()
                .stream().map(d -> CatalogueMapper.summary(d, clock)).toList();

        Map<String, List<Facet>> facets = new LinkedHashMap<>();
        facets.put("domain", jdbc.sql("SELECT d.domain_code AS v, dm.name AS l, COUNT(*) AS n " + DatasetRepository.BASE_FROM
                        + " WHERE " + base + " GROUP BY d.domain_code, dm.name ORDER BY n DESC, v")
                .params(params).query((rs, i) -> new Facet(rs.getString("v"), rs.getString("l"), rs.getLong("n"))).list());
        facets.put("certification", jdbc.sql("SELECT d.certification_status AS v, COUNT(*) AS n " + DatasetRepository.BASE_FROM
                        + " WHERE " + base + " GROUP BY d.certification_status ORDER BY n DESC, v")
                .params(params).query((rs, i) -> new Facet(rs.getString("v"),
                        CatalogueMapper.CERT_LABELS.getOrDefault(rs.getString("v"), rs.getString("v")), rs.getLong("n")))
                .list());
        facets.put("source", jdbc.sql("SELECT d.source_system AS v, COUNT(*) AS n " + DatasetRepository.BASE_FROM
                        + " WHERE " + base + " GROUP BY d.source_system ORDER BY n DESC, v")
                .params(params).query((rs, i) -> new Facet(rs.getString("v"), null, rs.getLong("n"))).list());

        List<Term> terms = List.of();
        List<Owner> owners = List.of();
        if (!q.isEmpty()) {
            terms = jdbc.sql("""
                    SELECT TOP 5 id, term, definition FROM dt.glossary_term
                    WHERE term LIKE :like ESCAPE '\\' OR definition LIKE :like ESCAPE '\\' ORDER BY term""")
                    .param("like", params.get("like"))
                    .query((rs, i) -> new Term(rs.getString("id"), rs.getString("term"), rs.getString("definition")))
                    .list();
            owners = jdbc.sql("""
                    SELECT TOP 5 p.id, p.display_name, p.team FROM dt.person p
                    WHERE (p.display_name LIKE :like ESCAPE '\\' OR p.team LIKE :like ESCAPE '\\')
                      AND EXISTS (SELECT 1 FROM dt.dataset_profile x
                                  WHERE x.owner_person_id = p.id OR x.steward_person_id = p.id)
                    ORDER BY p.display_name""")
                    .param("like", params.get("like"))
                    .query((rs, i) -> new Owner(rs.getString("id"), rs.getString("display_name"), rs.getString("team")))
                    .list();
        }
        return new SearchResponse(total, query.page(), query.size(), items, facets, terms, owners);
    }

    @Override
    public int reindex() {
        return 0;
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
