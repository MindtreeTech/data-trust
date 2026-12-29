package com.datatrust.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScoringTest {

    final Scoring scoring = new Scoring(new QualityProperties(null).effectiveWeights());
    final Instant t0 = Instant.parse("2026-12-28T01:00:00Z");

    @Test
    void checkScoreRules() {
        assertThat(Scoring.checkScore("PASSED", null, null)).isEqualTo(100.0);
        assertThat(Scoring.checkScore("FAILED", 14L, 18240L)).isEqualTo(99.9);
        assertThat(Scoring.checkScore("FAILED", 250L, 1000L)).isEqualTo(75.0);
        assertThat(Scoring.checkScore("FAILED", 2000L, 1000L)).isEqualTo(0.0);
        assertThat(Scoring.checkScore("FAILED", null, null)).isEqualTo(0.0);
        assertThat(Scoring.checkScore("FAILED", 5L, 0L)).isEqualTo(0.0);
        assertThat(Scoring.checkScore("ERROR", 0L, 100L)).isEqualTo(0.0);
    }

    @Test
    void defaultWeightsFromTheDesign() {
        assertThat(scoring.weights()).containsEntry(Dimension.COMPLETENESS, 25).containsEntry(Dimension.ACCURACY, 30)
                .containsEntry(Dimension.TIMELINESS, 20).containsEntry(Dimension.UNIQUENESS, 15)
                .containsEntry(Dimension.VALIDITY, 10);
    }

    @Test
    void weightsAreConfigurable() {
        var custom = new QualityProperties(Map.of("ACCURACY", 50, "validity", 0)).effectiveWeights();
        assertThat(custom.get(Dimension.ACCURACY)).isEqualTo(50);
        assertThat(custom.get(Dimension.VALIDITY)).isZero();
        assertThat(custom.get(Dimension.COMPLETENESS)).isEqualTo(25);
    }

    @Test
    void latestRunOfEachRuleCounts() {
        var runs = List.of(
                new Scoring.RuleRun(1, Dimension.ACCURACY, 0, "FAILED", t0, 10),
                new Scoring.RuleRun(1, Dimension.ACCURACY, 100, "PASSED", t0.plusSeconds(60), 11),
                new Scoring.RuleRun(2, Dimension.ACCURACY, 50, "FAILED", t0, 12));
        var latest = Scoring.latestPerRule(runs);
        assertThat(latest).hasSize(2);
        assertThat(Scoring.dimensionScores(latest)).containsEntry(Dimension.ACCURACY, 75.0);
    }

    @Test
    void sameFinishTimeUsesHigherRunId() {
        var runs = List.of(new Scoring.RuleRun(1, Dimension.VALIDITY, 0, "FAILED", t0, 20),
                new Scoring.RuleRun(1, Dimension.VALIDITY, 100, "PASSED", t0, 21));
        assertThat(Scoring.latestPerRule(runs)).singleElement().extracting(Scoring.RuleRun::checkRunId).isEqualTo(21L);
    }

    @Test
    void overallIsWeightedOverDimensionsWithChecks() {
        Map<Dimension, Double> dims = new EnumMap<>(Dimension.class);
        dims.put(Dimension.COMPLETENESS, 100.0);
        dims.put(Dimension.ACCURACY, 80.0);
        // (25*100 + 30*80) / 55 = 89.09
        assertThat(scoring.overall(dims)).isEqualTo(89.1);
        dims.put(Dimension.TIMELINESS, 100.0);
        dims.put(Dimension.UNIQUENESS, 100.0);
        dims.put(Dimension.VALIDITY, 100.0);
        assertThat(scoring.overall(dims)).isEqualTo(94.0);
        assertThat(scoring.overall(Map.of())).isNull();
    }

    @Test
    void zeroSumOffsetsKeepTheOverall() {
        // the seed relies on +2,-1,+1,-2,-1 having a zero weighted sum
        Map<Dimension, Double> dims = new EnumMap<>(Dimension.class);
        double base = 93.0;
        double[] delta = {2, -1, 1, -2, -1};
        Dimension[] order = Dimension.values();
        for (int i = 0; i < order.length; i++) {
            dims.put(order[i], base + delta[i]);
        }
        assertThat(scoring.overall(dims)).isCloseTo(93.0, within(0.0001));
    }

    @Test
    void dayScoreCountsRunsAndPasses() {
        var runs = List.of(
                new Scoring.RuleRun(1, Dimension.COMPLETENESS, 100, "PASSED", t0, 1),
                new Scoring.RuleRun(2, Dimension.ACCURACY, 0, "FAILED", t0, 2),
                new Scoring.RuleRun(2, Dimension.ACCURACY, 100, "PASSED", t0.plusSeconds(5), 3));
        var day = scoring.score(runs);
        assertThat(day.checksRun()).isEqualTo(3);
        assertThat(day.checksPassed()).isEqualTo(2);
        assertThat(day.overall()).isEqualTo(100.0);
    }

    @Test
    void meanIgnoresNulls() {
        assertThat(Scoring.mean(Arrays.asList(90.0, null, 96.0))).isEqualTo(93.0);
        assertThat(Scoring.mean(List.of())).isNull();
    }
}
