package com.datatrust.workflow;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.Db;
import com.datatrust.common.audit.AuditService;
import com.datatrust.integration.EventPublisher;
import com.datatrust.integration.IntegrationGateway;
import com.datatrust.issues.IssueResolvedEvent;
import com.datatrust.issues.IssueService;
import com.datatrust.lineage.LineageService;
import com.datatrust.quality.CriticalCheckFailedEvent;
import com.datatrust.quality.QualityQueryService;
import com.datatrust.quality.ScoringService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dataset certification lifecycle: certify (owner sign-off, 12 months), suspend on a critical failure, restore when
 * the last open critical issue is resolved and the 30-day score is at least 90, and expire daily.
 */
@Service
public class CertificationService {

    private static final Logger log = LoggerFactory.getLogger(CertificationService.class);

    private final CatalogueService catalogue;
    private final ScoringService scoring;
    private final QualityQueryService quality;
    private final IssueService issues;
    private final LineageService lineage;
    private final EventPublisher events;
    private final IntegrationGateway integration;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final Clock clock;

    public CertificationService(CatalogueService catalogue, ScoringService scoring, QualityQueryService quality,
            IssueService issues, LineageService lineage, EventPublisher events, IntegrationGateway integration,
            AuditService audit, JdbcClient jdbc, Clock clock) {
        this.catalogue = catalogue;
        this.scoring = scoring;
        this.quality = quality;
        this.issues = issues;
        this.lineage = lineage;
        this.events = events;
        this.integration = integration;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public List<CertificationRules.Check> evaluate(DatasetRef d) {
        return CertificationRules.evaluate(new CertificationRules.Facts(d.ownerId(), d.description(),
                d.classification(), lineage.hasLineage(d.id()), quality.activeCriticalRuleCount(d.id()),
                scoring.score30d(d.id()), issues.openCriticalCount(d.id())));
    }

    @Transactional
    public void certify(DatasetRef d, String actor, String reason) {
        Instant now = clock.instant();
        Instant expires = now.atOffset(ZoneOffset.UTC).plusMonths(12).toInstant();
        catalogue.certify(d.id(), actor, now, expires);
        record(d, "CERTIFIED", actor, reason, "CERTIFIED");
    }

    @EventListener
    public void onCriticalFailure(CriticalCheckFailedEvent e) {
        DatasetRef d = catalogue.find(e.datasetId()).orElse(null);
        if (d == null || !"CERTIFIED".equals(d.certificationStatus())) {
            return;
        }
        catalogue.setCertificationStatus(d.id(), "SUSPENDED");
        record(d, "SUSPENDED", "system", "Critical check failed: " + e.ruleName()
                + (e.resultText() == null ? "" : " (" + e.resultText() + ")") + ", issue " + e.issueId(), "SUSPENDED");
        log.info("Certification of {} suspended by critical failure {}", d.qualifiedName(), e.ruleKey());
    }

    @EventListener
    public void onIssueResolved(IssueResolvedEvent e) {
        if (!"CRITICAL".equals(e.severity())) {
            return;
        }
        DatasetRef d = catalogue.find(e.datasetId()).orElse(null);
        if (d == null || !"SUSPENDED".equals(d.certificationStatus())) {
            return;
        }
        if (issues.openCriticalCount(d.id()) > 0) {
            return;
        }
        Double score30d = scoring.score30d(d.id());
        if (score30d == null || score30d < CertificationRules.MIN_SCORE_30D) {
            return;
        }
        catalogue.setCertificationStatus(d.id(), "CERTIFIED");
        record(d, "RESTORED", e.actor(), "Last open critical issue " + e.issueId() + " resolved", "CERTIFIED");
    }

    /** Daily: certifications past their expiry date become NOT_CERTIFIED (event EXPIRED). */
    @Scheduled(cron = "${dt.jobs.certification-expiry-cron:0 0 1 * * *}")
    @Transactional
    public int expire() {
        int n = 0;
        for (DatasetRef d : catalogue.certifiedExpiringBefore(clock.instant())) {
            catalogue.setCertificationStatus(d.id(), "NOT_CERTIFIED");
            record(d, "EXPIRED", "system", "Certification expired after 12 months", "NOT_CERTIFIED");
            integration.notifyTeams(new IntegrationGateway.TeamsMessage("Certification expired: " + d.qualifiedName(),
                    "The certification of " + d.qualifiedName() + " has expired. The owner (" + d.ownerName()
                            + ") can request recertification.", null, d.ownerName()));
            n++;
        }
        return n;
    }

    private void record(DatasetRef d, String event, String actor, String reason, String newStatus) {
        Double score30d = scoring.score30d(d.id());
        jdbc.sql("""
                INSERT INTO dt.certification_event (dataset_id, at, event, actor, reason, score_30d)
                VALUES (:id, :at, :event, :actor, :reason, :score)""")
                .param("id", d.id()).param("at", Db.ts(clock.instant())).param("event", event).param("actor", actor)
                .param("reason", reason).param("score", score30d == null ? null : BigDecimal.valueOf(score30d),
                        java.sql.Types.DECIMAL)
                .update();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("datasetId", d.id());
        data.put("dataset", d.qualifiedName());
        data.put("event", event);
        data.put("status", newStatus);
        data.put("reason", reason);
        data.put("score30d", score30d);
        events.publish(EventPublisher.TYPE_CERTIFICATION_CHANGED, "/datasets/" + d.qualifiedName(), data);
        audit.record(actor, "CERTIFICATION_" + event, "dataset", d.id(), data);
    }
}
