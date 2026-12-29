package com.datatrust.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.integration.EventPublisher;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.issues.IssueService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

class CheckRunIngestionServiceTest {

    static final Instant FINISHED = Instant.parse("2026-12-28T02:15:00Z");
    static final DatasetRef SPEND = new DatasetRef("ds-1", "gold.fact_vendor_spend", "Spend by invoice line", "desc",
            "FIN", "Finance", "p-owner", "p-owner", "Finance Data", "Finance Data", "p-steward", "S. Steward",
            "CONFIDENTIAL", "CERTIFIED", null, null, 4, null, "Databricks", "gold", "table", 1L, 98.0);

    CatalogueService catalogue = mock(CatalogueService.class);
    RuleRepository rules = mock(RuleRepository.class);
    CheckRunRepository runs = mock(CheckRunRepository.class);
    ScoringService scoring = mock(ScoringService.class);
    IssueService issues = mock(IssueService.class);
    EventPublisher events = mock(EventPublisher.class);
    IntegrationGateway integration = mock(IntegrationGateway.class);
    ApplicationEventPublisher appEvents = mock(ApplicationEventPublisher.class);
    CheckRunIngestionService service;

    static QualityRule rule(String key, String severity, boolean blocks) {
        return new QualityRule(7, key, 3, "ds-1", "gold.fact_vendor_spend", "Total matches SAP ledger",
                Dimension.ACCURACY, severity, "reconcile_sum", "{}", "quality-rules/finance/x.yml", "abc", "f.owner",
                true, blocks, null, null);
    }

    static CheckRunIngestionService.CheckResult result(String status, Integer version, Long failed, Long total,
            List<Map<String, Object>> sample) {
        return new CheckRunIngestionService.CheckResult("fin.vendor_spend.total_matches_ledger", version,
                "gold.fact_vendor_spend", FINISHED.minusSeconds(30), FINISHED, status, "0.34%", "<= 0.10%", failed,
                total, "0.34% difference", sample);
    }

    @BeforeEach
    void setUp() {
        service = new CheckRunIngestionService(catalogue, rules, runs, scoring, new MaskingService(), issues, events,
                integration, appEvents, TransactionOperations.withoutTransaction(), JsonMapper.builder().build(),
                Clock.fixed(FINISHED, ZoneOffset.UTC));
        when(catalogue.find("gold.fact_vendor_spend")).thenReturn(Optional.of(SPEND));
        when(catalogue.personalColumns("ds-1")).thenReturn(List.of("approver_email"));
        when(runs.insert(any())).thenReturn(42L);
    }

    @Test
    void criticalFailureRaisesIssueSuspendsAndAlerts() {
        when(rules.findActive("fin.vendor_spend.total_matches_ledger"))
                .thenReturn(Optional.of(rule("fin.vendor_spend.total_matches_ledger", "CRITICAL", true)));
        when(issues.raiseFromCheck(any())).thenReturn(new IssueService.RaisedIssue("DQ-1043", true));

        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-1",
                List.of(result("FAILED", null, null, null,
                        List.of(Map.of("invoice_id", "INV-1", "approver_email", "a@b.example"))))), "p-pipeline");

        assertThat(res.accepted()).isEqualTo(1);
        assertThat(res.blockPublication()).containsExactly("gold.fact_vendor_spend");
        assertThat(res.issuesCreated()).containsExactly("DQ-1043");
        assertThat(res.rejected()).isEmpty();

        ArgumentCaptor<CheckRunRepository.NewCheckRun> run = ArgumentCaptor.forClass(CheckRunRepository.NewCheckRun.class);
        verify(runs).insert(run.capture());
        assertThat(run.getValue().checkScore()).isZero();
        assertThat(run.getValue().ruleId()).isEqualTo(7L);
        assertThat(run.getValue().sampleExpiresAt()).isEqualTo(FINISHED.plus(CheckRunIngestionService.SAMPLE_RETENTION));

        ArgumentCaptor<String> sample = ArgumentCaptor.forClass(String.class);
        verify(runs).insertSample(eq(42L), sample.capture(), any());
        assertThat(sample.getValue()).contains("\"approver_email\":\"***\"").doesNotContain("a@b.example");

        verify(scoring).recompute("ds-1", LocalDate.of(2026, 12, 28));
        ArgumentCaptor<IssueService.CheckIssue> issue = ArgumentCaptor.forClass(IssueService.CheckIssue.class);
        verify(issues).raiseFromCheck(issue.capture());
        assertThat(issue.getValue().severity()).isEqualTo("CRITICAL");
        assertThat(issue.getValue().checkRunId()).isEqualTo(42L);
        verify(events).publish(eq(EventPublisher.TYPE_CHECK_FAILED), eq("/datasets/gold.fact_vendor_spend"), anyMap());
        verify(appEvents).publishEvent(any(CriticalCheckFailedEvent.class));
        verify(integration).notifyTeams(any());
    }

    @Test
    void reusedCriticalIssueDoesNotAlertTeamsAgain() {
        when(rules.findActive(anyString())).thenReturn(Optional.of(rule("k", "CRITICAL", false)));
        when(issues.raiseFromCheck(any())).thenReturn(new IssueService.RaisedIssue("DQ-1042", false));

        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-2",
                List.of(result("FAILED", null, null, null, null))), "p-pipeline");

        assertThat(res.issuesCreated()).isEmpty();
        assertThat(res.blockPublication()).isEmpty();
        verify(events).publish(eq(EventPublisher.TYPE_CHECK_FAILED), anyString(), anyMap());
        verify(appEvents).publishEvent(any(CriticalCheckFailedEvent.class));
        verify(integration, never()).notifyTeams(any());
        verify(runs, never()).insertSample(any(Long.class), anyString(), any());
    }

    @Test
    void mediumFailureRaisesIssueWithoutEventOrSuspension() {
        when(rules.findActive(anyString())).thenReturn(Optional.of(rule("k", "MEDIUM", false)));
        when(issues.raiseFromCheck(any())).thenReturn(new IssueService.RaisedIssue("DQ-1044", true));

        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-3",
                List.of(result("FAILED", null, 25L, 100L, null))), "p-pipeline");

        assertThat(res.issuesCreated()).containsExactly("DQ-1044");
        ArgumentCaptor<CheckRunRepository.NewCheckRun> run = ArgumentCaptor.forClass(CheckRunRepository.NewCheckRun.class);
        verify(runs).insert(run.capture());
        assertThat(run.getValue().checkScore()).isEqualTo(75.0);
        verify(events, never()).publish(anyString(), anyString(), anyMap());
        verify(appEvents, never()).publishEvent(any(Object.class));
    }

    @Test
    void passedResultOnlyRecordsAndScores() {
        when(rules.findVersion("fin.vendor_spend.total_matches_ledger", 3))
                .thenReturn(Optional.of(rule("fin.vendor_spend.total_matches_ledger", "CRITICAL", true)));

        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-4",
                List.of(result("passed", 3, 0L, 100L, null))), "p-pipeline");

        assertThat(res.accepted()).isEqualTo(1);
        assertThat(res.blockPublication()).isEmpty();
        verify(scoring).recompute(eq("ds-1"), any());
        verify(issues, never()).raiseFromCheck(any());
    }

    @Test
    void errorResultNeverBlocksOrRaisesIssues() {
        when(rules.findActive(anyString())).thenReturn(Optional.of(rule("k", "CRITICAL", true)));

        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-5",
                List.of(result("ERROR", null, null, null, null))), "p-pipeline");

        assertThat(res.accepted()).isEqualTo(1);
        assertThat(res.blockPublication()).isEmpty();
        verify(issues, never()).raiseFromCheck(any());
    }

    @Test
    void unknownDatasetRuleOrStatusIsRejected() {
        when(catalogue.find("gold.unknown")).thenReturn(Optional.empty());
        when(rules.findActive(anyString())).thenReturn(Optional.empty());
        var unknownDataset = new CheckRunIngestionService.CheckResult("k", null, "gold.unknown", null, FINISHED,
                "PASSED", null, null, null, null, null, null);
        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-6",
                List.of(unknownDataset, result("FAILED", null, null, null, null), result("WEIRD", null, null, null, null))),
                "p-pipeline");
        assertThat(res.accepted()).isZero();
        assertThat(res.rejected()).hasSize(3);
        verify(runs, never()).insert(any());
    }

    @Test
    void ruleOfAnotherDatasetIsRejected() {
        QualityRule other = new QualityRule(9, "k", 1, "ds-2", "gold.dim_vendor", "n", Dimension.VALIDITY, "LOW", "x",
                null, null, null, null, true, false, null, null);
        when(rules.findActive(anyString())).thenReturn(Optional.of(other));
        var res = service.ingest(new CheckRunIngestionService.CheckRunBatch("run-7",
                List.of(result("FAILED", null, null, null, null))), "p-pipeline");
        assertThat(res.rejected()).singleElement().extracting(CheckRunIngestionService.Rejected::reason)
                .asString().contains("Unknown rule");
    }
}
