package com.datatrust.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.audit.AuditService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RuleSyncServiceTest {

    static final DatasetRef DS = new DatasetRef("ds-1", "gold.fact_vendor_spend", "n", "d", "FIN", "Finance", "p-owner",
            "p-owner", "Finance Data", "Finance Data", "p-steward", "S. Steward", "INTERNAL", "CERTIFIED", null, null, 4,
            null, "Databricks", "gold", "table", 1L, 98.0);

    RuleRepository rules = mock(RuleRepository.class);
    CatalogueService catalogue = mock(CatalogueService.class);
    RuleSyncService service;

    @BeforeEach
    void setUp() {
        service = new RuleSyncService(rules, catalogue, mock(AuditService.class), JsonMapper.builder().build());
        when(catalogue.find("gold.fact_vendor_spend")).thenReturn(Optional.of(DS));
    }

    static QualityRule existing(long id, String key, String config, String severity) {
        return new QualityRule(id, key, 2, "ds-1", "gold.fact_vendor_spend", "Old name", Dimension.ACCURACY, severity,
                "reconcile_sum", config, "p", "c", "f.owner", true, false, null, null);
    }

    static RuleSyncService.RuleDef def(String key, Map<String, Object> config, String severity) {
        return new RuleSyncService.RuleDef(key, "gold.fact_vendor_spend", "Total matches SAP ledger", "ACCURACY",
                severity, "reconcile_sum", config, "quality-rules/finance/fact_vendor_spend.yml", "f.owner", true);
    }

    @Test
    void createsVersionsKeepsAndDeactivates() {
        when(rules.findActive("new.rule")).thenReturn(Optional.empty());
        when(rules.maxVersion("new.rule")).thenReturn(0);
        when(rules.findActive("changed.rule")).thenReturn(Optional.of(existing(2, "changed.rule", "{\"tolerance_pct\":0.1}", "CRITICAL")));
        when(rules.findActive("same.rule")).thenReturn(Optional.of(existing(3, "same.rule", "{\"b\":2,\"a\":1}", "CRITICAL")));
        when(rules.activeForDataset("ds-1")).thenReturn(List.of(existing(2, "changed.rule", "{}", "CRITICAL"),
                existing(3, "same.rule", "{}", "CRITICAL"), existing(4, "gone.rule", "{}", "LOW")));

        var result = service.sync(new RuleSyncService.SyncRequest("abc123", List.of(
                def("new.rule", Map.of("x", 1), "CRITICAL"),
                def("changed.rule", Map.of("tolerance_pct", 0.2), "CRITICAL"),
                def("same.rule", Map.of("a", 1, "b", 2), "critical"),
                new RuleSyncService.RuleDef("bad.rule", "gold.nope", "n", "ACCURACY", "LOW", "x", null, null, null, null))),
                "p-pipeline");

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.versioned()).isEqualTo(1);
        assertThat(result.unchanged()).isEqualTo(1);
        assertThat(result.deactivated()).isEqualTo(1);
        assertThat(result.skipped()).hasSize(1);
        verify(rules).insert(eq("new.rule"), eq(1), eq("ds-1"), anyString(), eq("ACCURACY"), eq("CRITICAL"), anyString(),
                anyString(), anyString(), eq("abc123"), eq("f.owner"), eq(true));
        verify(rules).deactivate(2);
        verify(rules).insert(eq("changed.rule"), eq(3), eq("ds-1"), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(), anyBoolean());
        verify(rules).updateMetadata(eq(3L), anyString(), anyString(), eq("abc123"), eq("f.owner"), eq(true));
        verify(rules).deactivate(4);
        verify(rules, never()).deactivate(3);
    }

    @Test
    void severityChangeCreatesNewVersion() {
        when(rules.findActive("r")).thenReturn(Optional.of(existing(5, "r", "{}", "MEDIUM")));
        when(rules.activeForDataset("ds-1")).thenReturn(List.of());
        var result = service.sync(new RuleSyncService.SyncRequest("c", List.of(def("r", Map.of(), "CRITICAL"))), "x");
        assertThat(result.versioned()).isEqualTo(1);
        verify(rules).deactivate(5);
        verify(rules).insert(eq("r"), anyInt(), any(), any(), any(), eq("CRITICAL"), any(), any(), any(), any(), any(),
                anyBoolean());
    }

    @Test
    void jsonComparisonIgnoresKeyOrderAndTreatsEmptyAsNull() {
        assertThat(service.sameJson("{\"a\":1,\"b\":[1,2]}", "{\"b\":[1,2],\"a\":1}")).isTrue();
        assertThat(service.sameJson("{\"a\":1}", "{\"a\":2}")).isFalse();
        assertThat(service.sameJson(null, "{}")).isTrue();
        assertThat(service.sameJson(null, null)).isTrue();
        assertThat(service.sameJson(null, "{\"a\":1}")).isFalse();
    }
}
