package com.datatrust.quality.web;

import com.datatrust.common.PageResult;
import com.datatrust.quality.CheckRun;
import com.datatrust.quality.CheckRunIngestionService;
import com.datatrust.quality.QualityDtos;
import com.datatrust.quality.QualityQueryService;
import com.datatrust.quality.RuleSyncService;
import com.datatrust.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Quality")
public class QualityController {

    private final QualityQueryService queries;
    private final RuleSyncService ruleSync;
    private final CheckRunIngestionService ingestion;
    private final CurrentUserProvider users;

    public QualityController(QualityQueryService queries, RuleSyncService ruleSync,
            CheckRunIngestionService ingestion, CurrentUserProvider users) {
        this.queries = queries;
        this.ruleSync = ruleSync;
        this.ingestion = ingestion;
        this.users = users;
    }

    @GetMapping("/domains/{code}/scorecard")
    public QualityDtos.Scorecard scorecard(@PathVariable String code, @RequestParam(defaultValue = "180") int days) {
        return queries.scorecard(users.current(), code, days);
    }

    @GetMapping("/datasets/{id}/quality")
    public QualityDtos.DatasetQuality datasetQuality(@PathVariable String id,
            @RequestParam(defaultValue = "90") int days) {
        return queries.datasetQuality(users.current(), id, days);
    }

    @GetMapping("/rules")
    public List<QualityDtos.Rule> rules(@RequestParam(required = false) String datasetId,
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return queries.rules(users.current(), datasetId, includeInactive);
    }

    @PostMapping("/rules/sync")
    @PreAuthorize("hasAnyRole('Pipeline', 'Admin')")
    public RuleSyncService.SyncResult syncRules(@Valid @RequestBody RuleSyncService.SyncRequest req) {
        return ruleSync.sync(req, users.current().id());
    }

    @PostMapping("/check-runs")
    @PreAuthorize("hasRole('Pipeline')")
    public CheckRunIngestionService.IngestResult ingest(@Valid @RequestBody CheckRunIngestionService.CheckRunBatch batch) {
        return ingestion.ingest(batch, users.current().id());
    }

    @GetMapping("/check-runs")
    public PageResult<CheckRun> checkRuns(@RequestParam(required = false) String datasetId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return queries.checkRuns(users.current(), datasetId, status, from, to, PageResult.safePage(page),
                PageResult.safeSize(size));
    }
}
