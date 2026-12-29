package com.datatrust.catalogue;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Response shapes of the catalogue API (contract section 6). */
public final class CatalogueDtos {

    private CatalogueDtos() {
    }

    public record Term(String id, String term, String definition) {
    }

    public record Owner(String id, String name, String team) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Facet(String value, String label, long count) {
    }

    public record SearchResponse(long total, int page, int size, List<DatasetSummary> items,
            Map<String, List<Facet>> facets, List<Term> terms, List<Owner> owners) {
    }

    public record Column(String name, String dataType, String description, String classification, boolean personal) {
    }

    public record DatasetDetail(String id, String qualifiedName, String name, String description, String domain,
            String domainName, String owner, String source, String layer, Double qualityScore, String certification,
            Long freshnessHours, Instant lastLoadAt, String steward, String classification, Long rowCount,
            List<String> sensitiveFields, Instant certifiedAt, Instant certificationExpiresAt,
            Integer freshnessSlaHours, String assetType, List<Column> columns, List<Term> terms, int activeRules) {
    }

    public record DatasetLink(String id, String qualifiedName) {
    }

    public record GlossaryEntry(String id, String term, String definition, String domain, String steward,
            List<DatasetLink> datasets) {
    }

    public record DomainInfo(String code, String name, long datasetCount, Double score, Double target) {
    }

    public record SearchQuery(String q, String domain, String certification, String source, int page, int size) {
    }
}
