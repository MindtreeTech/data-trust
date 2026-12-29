package com.datatrust.catalogue;

import com.datatrust.common.azure.AzureTokens;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Microsoft Purview adapter ({@code CATALOG_SOURCE=purview}): queries the Data Map search API and reads Atlas
 * entities with a managed identity token (scope {@code https://purview.azure.net/.default}). Purview qualified
 * names (e.g. {@code databricks://.../gold/fact_vendor_spend}) are mapped to the portal's {@code layer.table} form.
 */
@Component
@ConditionalOnProperty(name = "dt.catalogue.catalog-source", havingValue = "purview")
public class PurviewCatalogSource implements CatalogSource {

    private static final String SCOPE = "https://purview.azure.net/.default";
    private static final List<String> ENTITY_TYPES = List.of("azure_sql_table", "azure_sql_view", "databricks_table",
            "snowflake_table", "snowflake_view", "azure_datalake_gen2_resource_set", "powerbi_dataset");

    private final AzureTokens tokens;
    private final JsonMapper json;
    private final String endpoint;
    private final RestClient http = RestClient.create();

    public PurviewCatalogSource(AzureTokens tokens, JsonMapper json, CatalogueProperties props) {
        this.tokens = tokens;
        this.json = json;
        this.endpoint = props.purviewEndpoint() == null ? "" : props.purviewEndpoint().replaceAll("/+$", "");
    }

    @Override
    public String name() {
        return "purview";
    }

    @Override
    public List<CatalogAsset> fetchAssets() {
        if (endpoint.isBlank()) {
            return List.of();
        }
        List<CatalogAsset> out = new ArrayList<>();
        String continuation = null;
        do {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("keywords", "*");
            body.put("limit", 1000);
            body.put("filter", Map.of("or", ENTITY_TYPES.stream().map(t -> Map.of("entityType", t)).toList()));
            if (continuation != null) {
                body.put("continuationToken", continuation);
            }
            JsonNode page = post("/datamap/api/search/query?api-version=2023-09-01", body);
            for (JsonNode v : page.path("value")) {
                String qn = toPortalName(v.path("qualifiedName").asString(""));
                if (qn != null) {
                    String description = v.path("userDescription").asString(v.path("description").asString(null));
                    out.add(new CatalogAsset(qn, v.path("id").asString(null), description, null, null));
                }
            }
            continuation = page.path("continuationToken").asString(null);
        } while (continuation != null && !continuation.isBlank());
        return out;
    }

    /** Atlas lineage for one entity (used for the lineage cache refresh). */
    public JsonNode lineage(String guid, int depth) {
        String response = http.get()
                .uri(endpoint + "/datamap/api/atlas/v2/lineage/" + guid + "?direction=BOTH&depth=" + depth)
                .header("Authorization", "Bearer " + tokens.token(SCOPE))
                .retrieve().body(String.class);
        return json.readTree(response == null ? "{}" : response);
    }

    static String toPortalName(String purviewQualifiedName) {
        if (purviewQualifiedName == null || purviewQualifiedName.isBlank()) {
            return null;
        }
        String[] parts = purviewQualifiedName.replaceAll("[#?].*$", "").split("/");
        List<String> segs = new ArrayList<>();
        for (String p : parts) {
            if (!p.isBlank() && !p.endsWith(":")) {
                segs.add(p);
            }
        }
        if (segs.size() < 2) {
            return null;
        }
        String table = segs.get(segs.size() - 1).toLowerCase();
        String schema = segs.get(segs.size() - 2).toLowerCase();
        return schema + "." + table;
    }

    private JsonNode post(String path, Object body) {
        String response = http.post().uri(endpoint + path)
                .header("Authorization", "Bearer " + tokens.token(SCOPE))
                .header("Content-Type", "application/json")
                .body(json.writeValueAsString(body))
                .retrieve().body(String.class);
        return json.readTree(response == null ? "{}" : response);
    }
}
