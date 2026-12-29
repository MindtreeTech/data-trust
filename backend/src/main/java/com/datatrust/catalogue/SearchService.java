package com.datatrust.catalogue;

import com.datatrust.security.CurrentUser;

/** Port for catalogue search: {@code SEARCH_MODE=sql} (local) or {@code azure} (Azure AI Search). */
public interface SearchService {

    CatalogueDtos.SearchResponse search(CurrentUser user, CatalogueDtos.SearchQuery query);

    /** Pushes the catalogue to the search index (no-op for SQL search). Returns the number of documents. */
    int reindex();
}
