package com.datatrust.catalogue;

import java.time.Instant;
import java.util.List;

/** Port for the metadata engine: {@code CATALOG_SOURCE=seed} (Flyway seed) or {@code purview} (Purview Data Map). */
public interface CatalogSource {

    record CatalogAsset(String qualifiedName, String guid, String description, Long rowCount, Instant lastLoadAt) {
    }

    String name();

    List<CatalogAsset> fetchAssets();
}
