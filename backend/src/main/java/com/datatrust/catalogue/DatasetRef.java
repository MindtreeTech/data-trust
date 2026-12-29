package com.datatrust.catalogue;

import java.time.Instant;

/** A dataset as other modules see it (public API of the catalogue module). */
public record DatasetRef(String id, String qualifiedName, String name, String description, String domainCode,
        String domainName, String domainOwnerId, String ownerId, String ownerName, String ownerTeam, String stewardId,
        String stewardName, String classification, String certificationStatus, Instant certifiedAt,
        Instant certificationExpiresAt, Integer freshnessSlaHours, Instant lastLoadAt, String sourceSystem,
        String layer, String assetType, Long rowCount, Double qualityScore) {
}
