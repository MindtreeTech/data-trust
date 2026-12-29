package com.datatrust.quality;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.integration.EventPublisher;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.issues.IssueService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ingests check results from the quality engine ({@code POST /check-runs}). Each result is processed in its own
 * transaction: append {@code check_run} (+ masked sample), recompute the day's score, then for FAILED results raise
 * or reuse an issue by severity; CRITICAL also publishes {@code DataTrust.Quality.CheckFailed}, notifies Teams and
 * (via {@link CriticalCheckFailedEvent}) suspends certification. ServiceNow incidents are raised by the issue module.
 */
@Service
public class CheckRunIngestionService {

    private static final Logger log = LoggerFactory.getLogger(CheckRunIngestionService.class);
    public static final Duration SAMPLE_RETENTION = Duration.ofDays(30);

    public record CheckResult(@NotBlank String ruleKey, Integer ruleVersion, @NotBlank String dataset,
            Instant startedAt, @NotNull Instant finishedAt, @NotBlank String status, String observedValue,
            String expectedValue, Long failedRowCount, Long totalRowCount, String resultText,
            List<Map<String, Object>> maskedSample) {
    }

    public record CheckRunBatch(@NotBlank String runId, @NotNull @Valid List<CheckResult> results) {
    }

    public record Rejected(String ruleKey, String dataset, String reason) {
    }

    public record IngestResult(int accepted, List<String> blockPublication, List<String> issuesCreated,
            List<Rejected> rejected) {
    }

    private record Outcome(boolean blocks, String issueCreated) {
    }

    private final CatalogueService catalogue;
    private final RuleRepository rules;
    private final CheckRunRepository runs;
    private final ScoringService scoring;
    private final MaskingService masking;
    private final IssueService issues;
    private final EventPublisher events;
    private final IntegrationGateway integration;
    private final ApplicationEventPublisher appEvents;
    private final TransactionOperations tx;
    private final JsonMapper json;
    private final Clock clock;

    public CheckRunIngestionService(CatalogueService catalogue, RuleRepository rules, CheckRunRepository runs,
            ScoringService scoring, MaskingService masking, IssueService issues, EventPublisher events,
            IntegrationGateway integration, ApplicationEventPublisher appEvents, TransactionOperations tx,
            JsonMapper json, Clock clock) {
        this.catalogue = catalogue;
        this.rules = rules;
        this.runs = runs;
        this.scoring = scoring;
        this.masking = masking;
        this.issues = issues;
        this.events = events;
        this.integration = integration;
        this.appEvents = appEvents;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    public IngestResult ingest(CheckRunBatch batch, String actor) {
        int accepted = 0;
        Set<String> blocked = new LinkedHashSet<>();
        List<String> created = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        for (CheckResult r : batch.results()) {
            String status = r.status() == null ? "" : r.status().toUpperCase();
            if (!Set.of("PASSED", "FAILED", "ERROR").contains(status)) {
                rejected.add(new Rejected(r.ruleKey(), r.dataset(), "Unknown status " + r.status()));
                continue;
            }
            DatasetRef ds = catalogue.find(r.dataset()).orElse(null);
            if (ds == null) {
                rejected.add(new Rejected(r.ruleKey(), r.dataset(), "Unknown dataset"));
                continue;
            }
            QualityRule rule = (r.ruleVersion() == null ? rules.findActive(r.ruleKey())
                    : rules.findVersion(r.ruleKey(), r.ruleVersion())).orElse(null);
            if (rule == null || !rule.datasetId().equals(ds.id())) {
                rejected.add(new Rejected(r.ruleKey(), r.dataset(), "Unknown rule or rule version for this dataset"));
                continue;
            }
            try {
                Outcome o = tx.execute(s -> processOne(batch.runId(), r, status, ds, rule, actor));
                accepted++;
                if (o != null && o.blocks()) {
                    blocked.add(ds.qualifiedName());
                }
                if (o != null && o.issueCreated() != null) {
                    created.add(o.issueCreated());
                }
            } catch (RuntimeException ex) {
                log.warn("Check result {} for {} rejected: {}", r.ruleKey(), r.dataset(), ex.getMessage());
                rejected.add(new Rejected(r.ruleKey(), r.dataset(), "Processing failed: " + ex.getMessage()));
            }
        }
        return new IngestResult(accepted, List.copyOf(blocked), created, rejected);
    }

    private Outcome processOne(String runId, CheckResult r, String status, DatasetRef ds, QualityRule rule,
            String actor) {
        double score = Scoring.checkScore(status, r.failedRowCount(), r.totalRowCount());
        Instant finished = r.finishedAt();
        Instant started = r.startedAt() == null ? finished : r.startedAt();
        List<Map<String, Object>> sample = masking.mask(r.maskedSample(), catalogue.personalColumns(ds.id()));
        Instant sampleExpires = sample.isEmpty() ? null : finished.plus(SAMPLE_RETENTION);
        long checkRunId = runs.insert(new CheckRunRepository.NewCheckRun(runId, rule.id(), ds.id(), started, finished,
                status, r.observedValue(), r.expectedValue(), r.failedRowCount(), r.totalRowCount(), r.resultText(),
                score, sampleExpires));
        if (!sample.isEmpty()) {
            runs.insertSample(checkRunId, json.writeValueAsString(sample), sampleExpires);
        }
        scoring.recompute(ds.id(), finished.atOffset(ZoneOffset.UTC).toLocalDate());

        if (!"FAILED".equals(status)) {
            return new Outcome(false, null);
        }
        boolean blocks = rule.blocksPublication();
        String resultText = r.resultText() != null ? r.resultText() : r.observedValue();
        var raised = issues.raiseFromCheck(new IssueService.CheckIssue(ds, rule.ruleKey(), rule.name(),
                rule.severity(), checkRunId, resultText, actor));
        if ("CRITICAL".equals(rule.severity())) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("datasetId", ds.id());
            data.put("dataset", ds.qualifiedName());
            data.put("ruleKey", rule.ruleKey());
            data.put("ruleVersion", rule.version());
            data.put("check", rule.name());
            data.put("result", resultText);
            data.put("severity", rule.severity());
            data.put("checkRunId", checkRunId);
            data.put("issueId", raised.id());
            data.put("blocksPublication", blocks);
            data.put("finishedAt", finished.toString());
            events.publish(EventPublisher.TYPE_CHECK_FAILED, "/datasets/" + ds.qualifiedName(), data);
            appEvents.publishEvent(new CriticalCheckFailedEvent(ds.id(), ds.qualifiedName(), rule.ruleKey(),
                    rule.name(), checkRunId, raised.id(), resultText));
            if (raised.created()) {
                integration.notifyTeams(new IntegrationGateway.TeamsMessage(
                        "Critical data quality failure: " + ds.qualifiedName(),
                        rule.name() + ": " + (resultText == null ? "failed" : resultText) + ". Issue " + raised.id()
                                + (blocks ? ". Publication to Gold is blocked." : "."),
                        null, ds.ownerName() + "; consumers of " + ds.qualifiedName()));
            }
        }
        return new Outcome(blocks, raised.created() ? raised.id() : null);
    }

    /** Daily: purge failure samples older than 30 days. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "${dt.jobs.sample-purge-cron:0 15 1 * * *}")
    public int purgeSamples() {
        int n = runs.purgeSamples(clock.instant());
        if (n > 0) {
            log.info("Purged {} expired failure samples", n);
        }
        return n;
    }
}
