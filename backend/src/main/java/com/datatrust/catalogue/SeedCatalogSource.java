package com.datatrust.catalogue;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Local stand-in for Purview: the catalogue is loaded by the Flyway seed, so there is nothing to pull. */
@Component
@ConditionalOnProperty(name = "dt.catalogue.catalog-source", havingValue = "seed", matchIfMissing = true)
public class SeedCatalogSource implements CatalogSource {

    @Override
    public String name() {
        return "seed";
    }

    @Override
    public List<CatalogAsset> fetchAssets() {
        return List.of();
    }
}
