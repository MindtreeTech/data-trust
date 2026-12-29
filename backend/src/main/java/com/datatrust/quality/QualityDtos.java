package com.datatrust.quality;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class QualityDtos {

    private QualityDtos() {
    }

    public record TrendPoint(LocalDate date, Double score, Double target) {
    }

    public record DimensionScore(String dimension, Double score, int weight) {
    }

    /** Contract {@code FailingCheck}. */
    public record FailingCheck(long checkRunId, String datasetId, String dataset, String ruleKey, String check,
            String result, String severity, String dimension, String owner, Instant finishedAt) {
    }

    /** Contract {@code Rule}. */
    public record Rule(long id, String ruleKey, int version, String dataset, String datasetId, String name,
            String dimension, String severity, String expectationType, String gitPath, String gitCommit,
            boolean active, boolean blocksPublication, String lastStatus, Instant lastRunAt) {

        static Rule of(QualityRule r) {
            return new Rule(r.id(), r.ruleKey(), r.version(), r.datasetQualifiedName(), r.datasetId(), r.name(),
                    r.dimension().name(), r.severity(), r.expectationType(), r.gitPath(), r.gitCommit(), r.active(),
                    r.blocksPublication(), r.lastStatus(), r.lastRunAt());
        }
    }

    public record Scorecard(String domain, String domainName, Double overallScore, Double target, long checksToday,
            Double passRateToday, long criticalFailures, long criticalPastSla, Double certifiedPct,
            Double certifiedChange90d, List<TrendPoint> trend, List<DimensionScore> dimensions,
            List<FailingCheck> failingChecks) {
    }

    public record DatasetQuality(String datasetId, String dataset, Double score, Double score30d,
            List<TrendPoint> trend, List<DimensionScore> dimensions, List<FailingCheck> failingChecks,
            List<Rule> rules) {
    }
}
