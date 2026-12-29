package com.datatrust.catalogue.web;

import com.datatrust.catalogue.CatalogueDtos;
import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.SearchService;
import com.datatrust.common.PageResult;
import com.datatrust.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Catalogue")
public class CatalogueController {

    private final CatalogueService catalogue;
    private final SearchService search;
    private final CurrentUserProvider users;

    public CatalogueController(CatalogueService catalogue, SearchService search, CurrentUserProvider users) {
        this.catalogue = catalogue;
        this.search = search;
        this.users = users;
    }

    @GetMapping("/search")
    public CatalogueDtos.SearchResponse search(@RequestParam(required = false) String q,
            @RequestParam(required = false) String domain, @RequestParam(required = false) String certification,
            @RequestParam(required = false) String source, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        var query = new CatalogueDtos.SearchQuery(q, domain, certification, source, PageResult.safePage(page),
                PageResult.safeSize(size));
        return search.search(users.current(), query);
    }

    @GetMapping("/datasets/{id}")
    public CatalogueDtos.DatasetDetail dataset(@PathVariable String id) {
        return catalogue.detail(users.current(), id);
    }

    @GetMapping("/glossary")
    public List<CatalogueDtos.GlossaryEntry> glossary(@RequestParam(required = false) String q) {
        return catalogue.glossary(users.current(), q);
    }

    @GetMapping("/domains")
    public List<CatalogueDtos.DomainInfo> domains() {
        return catalogue.domains();
    }
}
