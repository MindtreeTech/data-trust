package com.datatrust.catalogue;

import com.datatrust.common.audit.AuditService;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.integration.IntegrationMessageRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Catalogue scheduled jobs: hourly freshness check and daily Purview sync. */
@Component
public class CatalogueJobs {

    private static final Logger log = LoggerFactory.getLogger(CatalogueJobs.class);

    private final CatalogueService catalogue;
    private final CatalogSource source;
    private final SearchService search;
    private final IntegrationGateway integration;
    private final IntegrationMessageRepository messages;
    private final AuditService audit;
    private final Clock clock;
    private final String portalUrl;

    public CatalogueJobs(CatalogueService catalogue, CatalogSource source, SearchService search,
            IntegrationGateway integration, IntegrationMessageRepository messages, AuditService audit, Clock clock,
            com.datatrust.integration.IntegrationProperties props) {
        this.catalogue = catalogue;
        this.source = source;
        this.search = search;
        this.integration = integration;
        this.messages = messages;
        this.audit = audit;
        this.clock = clock;
        this.portalUrl = props.portalUrl() == null ? "http://localhost:4200" : props.portalUrl();
    }

    /** Datasets whose last load is older than their freshness SLA: TIMELINESS alert to engineering (Teams), once a day. */
    @Scheduled(cron = "${dt.jobs.freshness-cron:0 5 * * * *}")
    public int freshnessCheck() {
        Instant now = clock.instant();
        Instant startOfDay = now.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC);
        int alerts = 0;
        for (DatasetRef d : catalogue.all()) {
            if (d.lastLoadAt() == null || d.freshnessSlaHours() == null) {
                continue;
            }
            long ageHours = Duration.between(d.lastLoadAt(), now).toHours();
            if (ageHours <= d.freshnessSlaHours()) {
                continue;
            }
            String title = "TIMELINESS alert: " + d.qualifiedName() + " is late";
            if (messages.existsSince("TEAMS", title, startOfDay)) {
                continue;
            }
            integration.notifyTeams(new IntegrationGateway.TeamsMessage(title,
                    "Last load " + ageHours + " h ago; freshness SLA is " + d.freshnessSlaHours() + " h. Owner: "
                            + d.ownerName() + ".",
                    portalUrl + "/datasets/" + d.id(), "Data Engineering"));
            alerts++;
        }
        if (alerts > 0) {
            log.info("Freshness check raised {} alerts", alerts);
        }
        return alerts;
    }

    /** Daily metadata pull (Purview mode); a no-op for the seed catalogue. */
    @Scheduled(cron = "${dt.jobs.catalog-sync-cron:0 0 2 * * *}")
    public int catalogSync() {
        if (!"purview".equals(source.name())) {
            return 0;
        }
        return syncNow("system");
    }

    public int syncNow(String actor) {
        var assets = source.fetchAssets();
        int updated = catalogue.applyCatalogAssets(assets);
        audit.record(actor, "CATALOG_SYNC", "catalogue", source.name(),
                Map.of("assets", assets.size(), "updated", updated));
        return updated;
    }

    public int reindexNow(String actor) {
        int docs = search.reindex();
        audit.record(actor, "SEARCH_REINDEX", "catalogue", null, Map.of("documents", docs));
        return docs;
    }
}
