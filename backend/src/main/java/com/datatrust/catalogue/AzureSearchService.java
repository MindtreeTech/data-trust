package com.datatrust.catalogue;

import com.datatrust.catalogue.CatalogueDtos.Facet;
import com.datatrust.catalogue.CatalogueDtos.SearchQuery;
import com.datatrust.catalogue.CatalogueDtos.SearchResponse;
import com.datatrust.common.azure.AzureTokens;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Visibility;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Azure AI Search adapter ({@code SEARCH_MODE=azure}) using the REST API with a managed identity token.
 * The index holds one document per dataset; results are re-read from SQL and re-checked for visibility.
 */
@Service
@ConditionalOnProperty(name = "dt.catalogue.search-mode", havingValue = "azure")
public class AzureSearchService implements SearchService {

    private static final String API_VERSION = "2024-07-01";
    private static final String SCOPE = "https://search.azure.com/.default";

    private final DatasetRepository repo;
    private final AzureTokens tokens;
    private final JsonMapper json;
    private final Clock clock;
    private final String endpoint;
    private final String index;
    private final RestClient http = RestClient.create();

    public AzureSearchService(DatasetRepository repo, AzureTokens tokens, JsonMapper json, Clock clock,
            CatalogueProperties props) {
        this.repo = repo;
        this.tokens = tokens;
        this.json = json;
        this.clock = clock;
        this.endpoint = props.searchEndpoint() == null ? "" : props.searchEndpoint().replaceAll("/+$", "");
        this.index = props.searchIndex() == null || props.searchIndex().isBlank() ? "datasets" : props.searchIndex();
    }

    @Override
    public SearchResponse search(CurrentUser user, SearchQuery query) {
        List<String> filters = new ArrayList<>();
        if (!user.allDomains()) {
            filters.add("search.in(domain, '" + String.join(",", user.domains()) + "', ',')");
        }
        if (!user.privileged()) {
            String uid = odata(user.id());
            filters.add("(classification ne 'RESTRICTED' or ownerId eq '" + uid + "' or domainOwnerId eq '" + uid + "')");
        }
        List<String> facetFilters = new ArrayList<>(filters);
        if (query.domain() != null && !query.domain().isBlank()) {
            filters.add("domain eq '" + odata(query.domain()) + "'");
        }
        if (query.certification() != null && !query.certification().isBlank()) {
            filters.add("certification eq '" + odata(query.certification().toUpperCase()) + "'");
        }
        if (query.source() != null && !query.source().isBlank()) {
            filters.add("source eq '" + odata(query.source()) + "'");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("search", query.q() == null || query.q().isBlank() ? "*" : query.q());
        body.put("searchMode", "all");
        body.put("count", true);
        body.put("top", query.size());
        body.put("skip", query.page() * query.size());
        body.put("select", "id");
        if (!filters.isEmpty()) {
            body.put("filter", String.join(" and ", filters));
        }
        JsonNode result = post("/indexes/" + index + "/docs/search", body);
        List<String> ids = new ArrayList<>();
        result.path("value").forEach(v -> ids.add(v.path("id").asString()));
        long total = result.path("@odata.count").asLong(ids.size());

        Map<String, Object> facetBody = new LinkedHashMap<>(body);
        facetBody.put("top", 0);
        facetBody.put("skip", 0);
        facetBody.put("facets", List.of("domain,count:50", "certification,count:10", "source,count:20"));
        if (facetFilters.isEmpty()) {
            facetBody.remove("filter");
        } else {
            facetBody.put("filter", String.join(" and ", facetFilters));
        }
        JsonNode facetResult = post("/indexes/" + index + "/docs/search", facetBody);
        Map<String, List<Facet>> facets = new LinkedHashMap<>();
        for (String f : List.of("domain", "certification", "source")) {
            List<Facet> list = new ArrayList<>();
            facetResult.path("@search.facets").path(f).forEach(n -> {
                String value = n.path("value").asString();
                String label = "certification".equals(f) ? CatalogueMapper.CERT_LABELS.getOrDefault(value, value) : null;
                list.add(new Facet(value, label, n.path("count").asLong()));
            });
            facets.put(f, list);
        }

        List<DatasetSummary> items = List.of();
        if (!ids.isEmpty()) {
            Map<String, DatasetRef> byId = repo.findWhere("d.id IN (:ids)", Map.of("ids", ids)).stream()
                    .collect(Collectors.toMap(DatasetRef::id, Function.identity()));
            items = ids.stream().map(byId::get)
                    .filter(d -> d != null && Visibility.canSee(user, d.domainCode(), d.classification(), d.ownerId(),
                            d.domainOwnerId()))
                    .map(d -> CatalogueMapper.summary(d, clock)).toList();
        }
        return new SearchResponse(total, query.page(), query.size(), items, facets, List.of(), List.of());
    }

    @Override
    @Scheduled(cron = "${dt.catalogue.reindex-cron:0 30 2 * * *}")
    public int reindex() {
        if (endpoint.isBlank()) {
            return 0;
        }
        List<DatasetRef> all = repo.findAll();
        int sent = 0;
        for (int i = 0; i < all.size(); i += 500) {
            List<Map<String, Object>> docs = new ArrayList<>();
            for (DatasetRef d : all.subList(i, Math.min(all.size(), i + 500))) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("@search.action", "mergeOrUpload");
                doc.put("id", d.id());
                doc.put("qualifiedName", d.qualifiedName());
                doc.put("name", d.name());
                doc.put("description", d.description());
                doc.put("domain", d.domainCode());
                doc.put("owner", d.ownerName());
                doc.put("ownerId", d.ownerId());
                doc.put("domainOwnerId", d.domainOwnerId());
                doc.put("classification", d.classification());
                doc.put("certification", d.certificationStatus());
                doc.put("source", d.sourceSystem());
                doc.put("columns", repo.columns(d.id()).stream().map(CatalogueDtos.Column::name).toList());
                doc.put("terms", repo.termsForDataset(d.id()).stream().map(CatalogueDtos.Term::term).toList());
                doc.put("qualityScore", d.qualityScore());
                docs.add(doc);
            }
            post("/indexes/" + index + "/docs/index", Map.of("value", docs));
            sent += docs.size();
        }
        return sent;
    }

    private JsonNode post(String path, Object body) {
        String response = http.post().uri(endpoint + path + "?api-version=" + API_VERSION)
                .header("Authorization", "Bearer " + tokens.token(SCOPE))
                .header("Content-Type", "application/json")
                .body(json.writeValueAsString(body))
                .retrieve().body(String.class);
        return json.readTree(response == null ? "{}" : response);
    }

    private static String odata(String s) {
        return s.replace("'", "''");
    }
}
