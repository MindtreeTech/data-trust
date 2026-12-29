package com.datatrust.workflow.devseed;

import com.datatrust.common.Db;
import com.datatrust.common.SeedConfig;
import com.datatrust.common.time.BusinessCalendar;
import com.datatrust.issues.SlaPolicy;
import com.datatrust.security.AuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Dev only: keeps the synthetic seed looking current whenever the stack runs. Seed timestamps were written relative
 * to the seed time ({@code dt.dev_seed_anchor}); at startup (and daily) this shifts seed datasets, issues and
 * approvals by the time elapsed since then, places the SLA of seeded open issues at their intended business-time
 * offset from now (e.g. DQ-1042 "Past by 3 h"), fills daily score gaps by carrying the last score forward, and appends
 * today's copy of each active rule's latest check run when none ran today. {@code check_run} stays append-only.
 */
@Component
public class DevSeedAdjuster {

    private static final Logger log = LoggerFactory.getLogger(DevSeedAdjuster.class);

    private final JdbcClient jdbc;
    private final BusinessCalendar calendar;
    private final TransactionOperations tx;
    private final Clock clock;
    private final boolean enabled;

    public DevSeedAdjuster(JdbcClient jdbc, BusinessCalendar calendar, TransactionOperations tx, Clock clock,
            @Value("${dt.seed.enabled:}") String explicit, @Value("${dt.seed.adjust:true}") boolean adjust,
            AuthProperties auth) {
        this.jdbc = jdbc;
        this.calendar = calendar;
        this.tx = tx;
        this.clock = clock;
        this.enabled = adjust && SeedConfig.seedEnabled(explicit, auth);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        run();
    }

    @Scheduled(cron = "${dt.seed.adjust-cron:0 10 0 * * *}", zone = "UTC")
    public void daily() {
        run();
    }

    public void run() {
        if (!enabled) {
            return;
        }
        try {
            Integer exists = jdbc.sql("SELECT CASE WHEN OBJECT_ID('dt.dev_seed_anchor') IS NULL THEN 0 ELSE 1 END")
                    .query(Integer.class).single();
            if (exists == null || exists == 0) {
                return;
            }
            tx.executeWithoutResult(s -> adjust());
        } catch (RuntimeException ex) {
            log.warn("Dev seed adjustment skipped: {}", ex.getMessage());
        }
    }

    record SeedIssue(String id, String severity, String status, Integer slaOffset, Instant createdAt) {
    }

    void adjust() {
        Instant now = clock.instant();
        Instant anchor = jdbc.sql("SELECT TOP 1 anchor_at FROM dt.dev_seed_anchor")
                .query((rs, i) -> Db.instant(rs, "anchor_at")).optional().orElse(null);
        if (anchor == null) {
            return;
        }
        long delta = Duration.between(anchor, now).toSeconds();
        if (delta > 60) {
            String issues = "SELECT entity_id FROM dt.dev_seed_clock WHERE entity = 'ISSUE'";
            String approvals = "SELECT entity_id FROM dt.dev_seed_clock WHERE entity = 'APPROVAL'";
            jdbc.sql("UPDATE dt.dataset_profile SET last_load_at = DATEADD(second, :d, last_load_at) "
                    + "WHERE last_load_at IS NOT NULL").param("d", (int) delta).update();
            jdbc.sql("UPDATE dt.data_issue SET created_at = DATEADD(second, :d, created_at), "
                    + "updated_at = DATEADD(second, :d, updated_at), sla_due_at = DATEADD(second, :d, sla_due_at), "
                    + "resolved_at = DATEADD(second, :d, resolved_at) WHERE id IN (" + issues + ")")
                    .param("d", (int) delta).update();
            jdbc.sql("UPDATE dt.issue_event SET at = DATEADD(second, :d, at) WHERE issue_id IN (" + issues + ")")
                    .param("d", (int) delta).update();
            jdbc.sql("UPDATE dt.approval_request SET requested_at = DATEADD(second, :d, requested_at), "
                    + "decided_at = DATEADD(second, :d, decided_at) WHERE id IN (" + approvals + ")")
                    .param("d", (int) delta).update();
            jdbc.sql("UPDATE dt.approval_event SET at = DATEADD(second, :d, at) WHERE approval_id IN (" + approvals + ")")
                    .param("d", (int) delta).update();
        }
        // Place seeded open issues at their intended business-time distance from the SLA.
        List<SeedIssue> seeded = jdbc.sql("""
                SELECT i.id, i.severity, i.status, c.sla_offset_minutes, i.created_at
                FROM dt.dev_seed_clock c JOIN dt.data_issue i ON i.id = c.entity_id
                WHERE c.entity = 'ISSUE' AND c.sla_offset_minutes IS NOT NULL
                  AND i.status NOT IN ('RESOLVED', 'CLOSED')""")
                .query((rs, i) -> new SeedIssue(rs.getString("id"), rs.getString("severity"), rs.getString("status"),
                        Db.integer(rs, "sla_offset_minutes"), Db.instant(rs, "created_at")))
                .list();
        for (SeedIssue si : seeded) {
            Instant due = calendar.plusBusinessMinutes(now, si.slaOffset());
            Instant created = calendar.plusBusinessMinutes(due, -SlaPolicy.businessMinutes(si.severity()));
            long shift = Duration.between(si.createdAt(), created).toSeconds();
            jdbc.sql("UPDATE dt.data_issue SET sla_due_at = :due, created_at = :created, "
                    + "updated_at = DATEADD(second, :s, updated_at) WHERE id = :id")
                    .param("due", Db.ts(due)).param("created", Db.ts(created)).param("s", (int) shift)
                    .param("id", si.id()).update();
            jdbc.sql("UPDATE dt.issue_event SET at = DATEADD(second, :s, at) WHERE issue_id = :id")
                    .param("s", (int) shift).param("id", si.id()).update();
        }
        LocalDate today = now.atOffset(ZoneOffset.UTC).toLocalDate();
        // Carry the last daily score forward to today (dev only; a real day is recalculated from check runs).
        int filled = jdbc.sql("""
                WITH last AS (
                  SELECT q.*, ROW_NUMBER() OVER (PARTITION BY q.dataset_id ORDER BY q.score_date DESC) AS rn
                  FROM dt.quality_score q),
                n AS (SELECT TOP (800) CAST(ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS INT) AS k
                      FROM sys.all_objects a CROSS JOIN sys.all_objects b)
                INSERT INTO dt.quality_score (dataset_id, score_date, completeness, accuracy, timeliness, uniqueness,
                  validity, overall, checks_run, checks_passed, calculated_at)
                SELECT l.dataset_id, DATEADD(day, n.k, l.score_date), l.completeness, l.accuracy, l.timeliness,
                       l.uniqueness, l.validity, l.overall, l.checks_run, l.checks_passed, :now
                FROM last l JOIN n ON DATEADD(day, n.k, l.score_date) <= :today
                WHERE l.rn = 1""")
                .param("now", Db.ts(now)).param("today", today).update();
        // Append today's run for active rules whose latest run is older than today (keeps "checks today" alive).
        Instant startOfDay = today.atStartOfDay().toInstant(ZoneOffset.UTC);
        long sinceMidnight = Duration.between(startOfDay, now).toMinutes();
        int appended = jdbc.sql("""
                WITH latest AS (
                  SELECT c.*, ROW_NUMBER() OVER (PARTITION BY c.rule_id ORDER BY c.finished_at DESC, c.id DESC) AS rn
                  FROM dt.check_run c JOIN dt.quality_rule r ON r.id = c.rule_id AND r.active = 1),
                stale AS (SELECT * FROM latest WHERE rn = 1 AND finished_at < :startOfDay),
                mx AS (SELECT MAX(finished_at) AS m FROM stale)
                INSERT INTO dt.check_run (run_id, rule_id, dataset_id, started_at, finished_at, status, observed_value,
                  expected_value, failed_row_count, total_row_count, result_text, check_score, sample_expires_at)
                SELECT :runId, s.rule_id, s.dataset_id,
                       DATEADD(second, -45, DATEADD(minute, -(:base + DATEDIFF(minute, s.finished_at, mx.m) % :window), :now)),
                       DATEADD(minute, -(:base + DATEDIFF(minute, s.finished_at, mx.m) % :window), :now),
                       s.status, s.observed_value, s.expected_value, s.failed_row_count, s.total_row_count,
                       s.result_text, s.check_score, NULL
                FROM stale s CROSS JOIN mx""")
                .param("startOfDay", Db.ts(startOfDay)).param("now", Db.ts(now))
                .param("base", sinceMidnight >= 6 ? 5 : 0).param("window", Math.max(1, Math.min(600, sinceMidnight - 6)))
                .param("runId", "dev-refresh-" + today).update();
        jdbc.sql("UPDATE dt.dev_seed_anchor SET anchor_at = :now").param("now", Db.ts(now)).update();
        log.info("Dev seed adjusted: shifted {} s, {} issue SLAs placed, {} score days filled, {} check runs appended",
                Math.max(0, delta), seeded.size(), filled, appended);
    }
}
