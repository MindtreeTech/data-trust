package com.datatrust.quality;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Scoring rules (FR-4, contract section 6): check score, dimension score (mean check score of the latest run of
 * each active rule that day) and the weighted overall score over the dimensions that have checks.
 */
public final class Scoring {

    /** One check run of an active rule. */
    public record RuleRun(long ruleId, Dimension dimension, double checkScore, String status, Instant finishedAt,
            long checkRunId) {
    }

    public record DayScore(Map<Dimension, Double> dimensions, Double overall, int checksRun, int checksPassed) {
    }

    private final Map<Dimension, Integer> weights;

    public Scoring(Map<Dimension, Integer> weights) {
        this.weights = new EnumMap<>(weights);
    }

    public Map<Dimension, Integer> weights() {
        return weights;
    }

    /** 100 if PASSED; FAILED with row counts: max(0, 100 × (1 − failed/total)); otherwise 0. */
    public static double checkScore(String status, Long failedRows, Long totalRows) {
        if ("PASSED".equals(status)) {
            return 100.0;
        }
        if ("FAILED".equals(status) && failedRows != null && totalRows != null && totalRows > 0) {
            double s = 100.0 * (1.0 - (double) failedRows / (double) totalRows);
            return round1(Math.max(0.0, Math.min(100.0, s)));
        }
        return 0.0;
    }

    /** Keeps the latest run of each rule (by finishedAt, then check run id). */
    public static List<RuleRun> latestPerRule(Collection<RuleRun> runs) {
        Map<Long, RuleRun> latest = new HashMap<>();
        for (RuleRun r : runs) {
            latest.merge(r.ruleId(), r, (a, b) -> {
                int c = a.finishedAt().compareTo(b.finishedAt());
                if (c != 0) {
                    return c > 0 ? a : b;
                }
                return a.checkRunId() >= b.checkRunId() ? a : b;
            });
        }
        return new ArrayList<>(latest.values());
    }

    public static Map<Dimension, Double> dimensionScores(Collection<RuleRun> latestRuns) {
        Map<Dimension, double[]> acc = new EnumMap<>(Dimension.class);
        for (RuleRun r : latestRuns) {
            double[] a = acc.computeIfAbsent(r.dimension(), d -> new double[2]);
            a[0] += r.checkScore();
            a[1] += 1;
        }
        Map<Dimension, Double> out = new EnumMap<>(Dimension.class);
        acc.forEach((d, a) -> out.put(d, round1(a[0] / a[1])));
        return out;
    }

    /** Σ(weight × dimension score) / Σ(weights of dimensions that have checks); null when no dimension has checks. */
    public Double overall(Map<Dimension, Double> dimensionScores) {
        double num = 0;
        double den = 0;
        for (var e : dimensionScores.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            int w = weights.getOrDefault(e.getKey(), 0);
            num += w * e.getValue();
            den += w;
        }
        return den == 0 ? null : round1(num / den);
    }

    /** Full day score from all runs of active rules that day. */
    public DayScore score(Collection<RuleRun> runsThatDay) {
        List<RuleRun> latest = latestPerRule(runsThatDay);
        Map<Dimension, Double> dims = dimensionScores(latest);
        int passed = (int) runsThatDay.stream().filter(r -> "PASSED".equals(r.status())).count();
        return new DayScore(dims, overall(dims), runsThatDay.size(), passed);
    }

    /** Mean of the given daily overall scores (e.g. the last 30), ignoring nulls. */
    public static Double mean(Collection<Double> values) {
        double sum = 0;
        int n = 0;
        for (Double v : values) {
            if (v != null) {
                sum += v;
                n++;
            }
        }
        return n == 0 ? null : round1(sum / n);
    }

    public static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
