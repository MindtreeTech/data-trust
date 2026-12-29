package com.datatrust.quality;

import com.datatrust.catalogue.CatalogueDtos.DomainInfo;
import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.ApiException;
import com.datatrust.common.Db;
import com.datatrust.common.PageResult;
import com.datatrust.issues.IssueService;
import com.datatrust.quality.QualityDtos.DatasetQuality;
import com.datatrust.quality.QualityDtos.DimensionScore;
import com.datatrust.quality.QualityDtos.FailingCheck;
import com.datatrust.quality.QualityDtos.Rule;
import com.datatrust.quality.QualityDtos.Scorecard;
import com.datatrust.quality.QualityDtos.TrendPoint;
import com.datatrust.security.CurrentUser;
import com.datatrust.security.Visibility;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read side of the quality module: scorecards, dataset quality, rules and check runs (FR-3, FR-4). */
@Service
public class QualityQueryService {

    private static final String LATEST_FAILING = """
            SELECT x.* FROM (
              SELECT c.id, c.dataset_id, d.qualified_name, r.rule_key, r.name AS rule_name, r.severity, r.dimension,
                     c.status, COALESCE(c.result_text, c.observed_value) AS result, c.finished_at,
                     o.display_name AS owner_name,
                     ROW_NUMBER() OVER (PARTITION BY c.rule_id ORDER BY c.finished_at DESC, c.id DESC) AS rn
              FROM dt.check_run c
              JOIN dt.quality_rule r ON r.id = c.rule_id AND r.active = 1
              JOIN dt.dataset_profile d ON d.id = c.dataset_id
              JOIN dt.person o ON o.id = d.owner_person_id
              WHERE %s
            ) x WHERE x.rn = 1 AND x.status <> 'PASSED'
            ORDER BY CASE x.severity WHEN 'CRITICAL' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, x.finished_at DESC
            """;

    private final CatalogueService catalogue;
    private final ScoreRepository scores;
    private final RuleRepository rules;
    private final CheckRunRepository runs;
    private final ScoringService scoring;
    private final IssueService issues;
    private final JdbcClient jdbc;
    private final Clock clock;

    public QualityQueryService(CatalogueService catalogue, ScoreRepository scores, RuleRepository rules,
            CheckRunRepository runs, ScoringService scoring, IssueService issues, JdbcClient jdbc, Clock clock) {
        this.catalogue = catalogue;
        this.scores = scores;
        this.rules = rules;
        this.runs = runs;
        this.scoring = scoring;
        this.issues = issues;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Scorecard scorecard(CurrentUser user, String code, int days) {
        DomainInfo domain = catalogue.domain(code).filter(d -> user.canSeeDomain(d.code()))
                .orElseThrow(() -> ApiException.notFound("Domain " + code));
        String scope = "d.domain_code = :domain AND " + Visibility.predicate("d");
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        p.put("domain", domain.code());

        List<DatasetRef> datasets = catalogue.visibleInDomain(user, domain.code());
        List<ScoreRepository.ScoreRow> latest = scores.latestForDatasets(scope, p);
        Double overall = Scoring.mean(latest.stream().map(ScoreRepository.ScoreRow::overall).toList());

        Instant now = clock.instant();
        LocalDate today = now.atOffset(ZoneOffset.UTC).toLocalDate();
        Map<String, Object> tp = new HashMap<>(p);
        tp.put("from", Db.ts(today.atStartOfDay().toInstant(ZoneOffset.UTC)));
        long[] today2 = jdbc.sql("""
                SELECT COUNT(*) AS n, SUM(CASE WHEN c.status = 'PASSED' THEN 1 ELSE 0 END) AS passed
                FROM dt.check_run c JOIN dt.dataset_profile d ON d.id = c.dataset_id
                WHERE c.finished_at >= :from AND """ + " " + scope)
                .params(tp).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("passed")}).single();
        Double passRate = today2[0] == 0 ? null : Db.round1(100.0 * today2[1] / today2[0]);

        List<FailingCheck> failing = failingChecks(scope, p);
        long criticalFailures = failing.stream().filter(f -> "CRITICAL".equals(f.severity())).count();
        long criticalPastSla = issues.openCriticalPastSla(user, domain.code());

        long total = datasets.size();
        long certifiedNow = datasets.stream().filter(d -> "CERTIFIED".equals(d.certificationStatus())).count();
        Map<String, Object> cp = new HashMap<>(p);
        cp.put("then", Db.ts(now.minus(java.time.Duration.ofDays(90))));
        long certifiedThen = jdbc.sql("""
                SELECT COUNT(*) FROM dt.dataset_profile d
                CROSS APPLY (SELECT TOP 1 e.event FROM dt.certification_event e
                             WHERE e.dataset_id = d.id AND e.at <= :then ORDER BY e.at DESC, e.id DESC) le
                WHERE le.event IN ('CERTIFIED', 'RESTORED') AND """ + " " + scope)
                .params(cp).query(Long.class).single();
        Double certifiedPct = total == 0 ? null : Db.round1(100.0 * certifiedNow / total);
        Double certifiedChange = total == 0 ? null : Db.round1(100.0 * (certifiedNow - certifiedThen) / total);

        int span = Math.max(1, Math.min(days, 730));
        List<TrendPoint> trend = scores.dailyMean(scope, p, today.minusDays(span - 1L)).stream()
                .map(e -> new TrendPoint(e.getKey(), e.getValue(), domain.target())).toList();

        List<DimensionScore> dims = new ArrayList<>();
        scoring.scoring().weights().forEach((dim, w) -> dims.add(new DimensionScore(dim.name(),
                Scoring.mean(latest.stream().map(s -> s.dimension(dim)).toList()), w)));

        return new Scorecard(domain.code(), domain.name(), overall, domain.target(), today2[0], passRate,
                criticalFailures, criticalPastSla, certifiedPct, certifiedChange, trend, dims, failing);
    }

    public DatasetQuality datasetQuality(CurrentUser user, String id, int days) {
        DatasetRef d = catalogue.requireVisible(user, id);
        LocalDate today = clock.instant().atOffset(ZoneOffset.UTC).toLocalDate();
        int span = Math.max(1, Math.min(days, 730));
        Double target = catalogue.domain(d.domainCode()).map(DomainInfo::target).orElse(95.0);
        List<ScoreRepository.ScoreRow> history = scores.history(d.id(), today.minusDays(span - 1L));
        List<TrendPoint> trend = history.stream().filter(s -> s.overall() != null)
                .map(s -> new TrendPoint(s.date(), s.overall(), target)).toList();
        List<ScoreRepository.ScoreRow> last = scores.latest(d.id(), 1);
        ScoreRepository.ScoreRow latest = last.isEmpty() ? null : last.get(0);
        List<DimensionScore> dims = new ArrayList<>();
        scoring.scoring().weights().forEach((dim, w) -> dims.add(new DimensionScore(dim.name(),
                latest == null ? null : latest.dimension(dim), w)));
        List<FailingCheck> failing = failingChecks("d.id = :ds", Map.of("ds", d.id()));
        List<Rule> ruleList = rules.activeForDataset(d.id()).stream().map(Rule::of).toList();
        return new DatasetQuality(d.id(), d.qualifiedName(), latest == null ? null : latest.overall(),
                scoring.score30d(d.id()), trend, dims, failing, ruleList);
    }

    /** Number of active CRITICAL rules of a dataset (certification rule). */
    public int activeCriticalRuleCount(String datasetId) {
        return (int) rules.activeForDataset(datasetId).stream().filter(r -> "CRITICAL".equals(r.severity())).count();
    }

    public List<Rule> rules(CurrentUser user, String datasetId, boolean includeInactive) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        StringBuilder w = new StringBuilder(Visibility.predicate("d"));
        if (!includeInactive) {
            w.append(" AND r.active = 1");
        }
        if (datasetId != null && !datasetId.isBlank()) {
            DatasetRef d = catalogue.requireVisible(user, datasetId);
            w.append(" AND r.dataset_id = :ds");
            p.put("ds", d.id());
        }
        return rules.list(w.toString(), p).stream().map(Rule::of).toList();
    }

    public PageResult<CheckRun> checkRuns(CurrentUser user, String datasetId, String status, String from, String to,
            int page, int size) {
        Map<String, Object> p = new HashMap<>(Visibility.params(user));
        StringBuilder w = new StringBuilder(Visibility.predicate("d"));
        if (datasetId != null && !datasetId.isBlank()) {
            DatasetRef d = catalogue.requireVisible(user, datasetId);
            w.append(" AND c.dataset_id = :ds");
            p.put("ds", d.id());
        }
        if (status != null && !status.isBlank()) {
            w.append(" AND c.status = :status");
            p.put("status", status.toUpperCase());
        }
        if (from != null && !from.isBlank()) {
            w.append(" AND c.finished_at >= :from");
            p.put("from", Db.ts(parseInstant(from, false)));
        }
        if (to != null && !to.isBlank()) {
            w.append(" AND c.finished_at < :to");
            p.put("to", Db.ts(parseInstant(to, true)));
        }
        return runs.page(w.toString(), p, page, size);
    }

    private List<FailingCheck> failingChecks(String scope, Map<String, ?> params) {
        return jdbc.sql(LATEST_FAILING.formatted(scope)).params(params)
                .query((rs, i) -> new FailingCheck(rs.getLong("id"), rs.getString("dataset_id"),
                        rs.getString("qualified_name"), rs.getString("rule_key"), rs.getString("rule_name"),
                        rs.getString("result"), rs.getString("severity"), rs.getString("dimension"),
                        rs.getString("owner_name"), Db.instant(rs, "finished_at")))
                .list();
    }

    /** Accepts an ISO instant or a date (a date as {@code to} is inclusive: the next day's start). */
    static Instant parseInstant(String s, boolean endOfDay) {
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            try {
                LocalDate d = LocalDate.parse(s);
                return (endOfDay ? d.plusDays(1) : d).atStartOfDay().toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException e2) {
                throw ApiException.badRequest("Invalid date '" + s + "'.");
            }
        }
    }
}
