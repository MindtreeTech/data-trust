package com.datatrust.catalogue;

import com.datatrust.common.Db;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

final class CatalogueMapper {

    static final Map<String, String> CERT_LABELS = Map.of("CERTIFIED", "Certified", "IN_REVIEW", "In review",
            "NOT_CERTIFIED", "Not certified", "SUSPENDED", "Suspended");

    private CatalogueMapper() {
    }

    static Long freshnessHours(DatasetRef d, Clock clock) {
        if (d.lastLoadAt() == null) {
            return null;
        }
        long h = Duration.between(d.lastLoadAt(), clock.instant()).toHours();
        return Math.max(0, h);
    }

    static DatasetSummary summary(DatasetRef d, Clock clock) {
        return new DatasetSummary(d.id(), d.qualifiedName(), d.name(), d.description(), d.domainCode(), d.domainName(),
                d.ownerName(), d.sourceSystem(), d.layer(), Db.round1(d.qualityScore()), d.certificationStatus(),
                freshnessHours(d, clock), d.lastLoadAt());
    }
}
