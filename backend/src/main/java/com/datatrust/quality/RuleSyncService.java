package com.datatrust.quality;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.audit.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rules-as-code sync ({@code POST /rules/sync}). A changed config, severity, dimension or expectation creates a new
 * version (previous version {@code active=0}); other metadata is updated in place. Active rules of the datasets in
 * the payload that are missing from it are deactivated.
 */
@Service
public class RuleSyncService {

    public record RuleDef(@NotBlank String ruleKey, @NotBlank String dataset, @NotBlank String name,
            @NotBlank String dimension, @NotBlank String severity, @NotBlank String expectationType,
            Map<String, Object> config, String gitPath, String reviewedBy, Boolean blocksPublication) {
    }

    public record SyncRequest(String gitCommit, @NotNull @Valid List<RuleDef> rules) {
    }

    public record SyncResult(int created, int versioned, int deactivated, int unchanged, List<String> skipped) {
    }

    private final RuleRepository rules;
    private final CatalogueService catalogue;
    private final AuditService audit;
    private final JsonMapper json;

    public RuleSyncService(RuleRepository rules, CatalogueService catalogue, AuditService audit, JsonMapper json) {
        this.rules = rules;
        this.catalogue = catalogue;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public SyncResult sync(SyncRequest req, String actor) {
        int created = 0;
        int versioned = 0;
        int unchanged = 0;
        int deactivated = 0;
        List<String> skipped = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        Set<String> datasetIds = new HashSet<>();
        for (RuleDef def : req.rules()) {
            Dimension dimension;
            try {
                dimension = Dimension.valueOf(def.dimension().toUpperCase());
            } catch (IllegalArgumentException e) {
                skipped.add(def.ruleKey() + ": unknown dimension " + def.dimension());
                continue;
            }
            String severity = def.severity().toUpperCase();
            if (!Set.of("CRITICAL", "MEDIUM", "LOW").contains(severity)) {
                skipped.add(def.ruleKey() + ": unknown severity " + def.severity());
                continue;
            }
            DatasetRef ds = catalogue.find(def.dataset()).orElse(null);
            if (ds == null) {
                skipped.add(def.ruleKey() + ": unknown dataset " + def.dataset());
                continue;
            }
            if (!seenKeys.add(def.ruleKey())) {
                skipped.add(def.ruleKey() + ": duplicate key in payload");
                continue;
            }
            datasetIds.add(ds.id());
            String config = def.config() == null ? null : json.writeValueAsString(def.config());
            boolean blocks = Boolean.TRUE.equals(def.blocksPublication());
            var current = rules.findActive(def.ruleKey());
            if (current.isEmpty()) {
                rules.insert(def.ruleKey(), rules.maxVersion(def.ruleKey()) + 1, ds.id(), def.name(), dimension.name(),
                        severity, def.expectationType(), config, def.gitPath(), req.gitCommit(), def.reviewedBy(), blocks);
                created++;
                continue;
            }
            QualityRule cur = current.get();
            boolean changed = !sameJson(cur.configJson(), config) || !cur.severity().equals(severity)
                    || cur.dimension() != dimension || !cur.expectationType().equals(def.expectationType())
                    || !cur.datasetId().equals(ds.id());
            if (changed) {
                rules.deactivate(cur.id());
                rules.insert(def.ruleKey(), cur.version() + 1, ds.id(), def.name(), dimension.name(), severity,
                        def.expectationType(), config, def.gitPath(), req.gitCommit(), def.reviewedBy(), blocks);
                versioned++;
            } else {
                rules.updateMetadata(cur.id(), def.name(), def.gitPath(),
                        req.gitCommit() == null ? cur.gitCommit() : req.gitCommit(), def.reviewedBy(), blocks);
                unchanged++;
            }
        }
        for (String datasetId : datasetIds) {
            for (QualityRule r : rules.activeForDataset(datasetId)) {
                if (!seenKeys.contains(r.ruleKey())) {
                    rules.deactivate(r.id());
                    deactivated++;
                }
            }
        }
        SyncResult result = new SyncResult(created, versioned, deactivated, unchanged, skipped);
        audit.record(actor, "RULE_SYNC", "quality_rule", req.gitCommit(), Map.of("created", created,
                "versioned", versioned, "deactivated", deactivated, "unchanged", unchanged, "skipped", skipped.size()));
        return result;
    }

    boolean sameJson(String a, String b) {
        if (a == null || b == null) {
            return Objects.equals(a == null ? null : json.readTree(a), b == null ? null : json.readTree(b))
                    || (isEmptyJson(a) && isEmptyJson(b));
        }
        JsonNode na = json.readTree(a);
        JsonNode nb = json.readTree(b);
        return na.equals(nb);
    }

    private boolean isEmptyJson(String s) {
        if (s == null) {
            return true;
        }
        JsonNode n = json.readTree(s);
        return n == null || n.isNull() || n.isEmpty();
    }
}
