package com.datatrust.catalogue;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code CATALOG_SOURCE=seed|purview}, {@code SEARCH_MODE=sql|azure} and the Azure endpoints. */
@ConfigurationProperties("dt.catalogue")
public record CatalogueProperties(String catalogSource, String searchMode, String purviewEndpoint,
        String searchEndpoint, String searchIndex) {
}
