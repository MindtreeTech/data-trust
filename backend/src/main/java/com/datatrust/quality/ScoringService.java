package com.datatrust.quality;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recomputes {@code dt.quality_score} for a dataset and day (UTC day) from the check runs. */
@Service
public class ScoringService {

    private final CheckRunRepository runs;
    private final ScoreRepository scores;
    private final Scoring scoring;
    private final Clock clock;

    public ScoringService(CheckRunRepository runs, ScoreRepository scores, QualityProperties props, Clock clock) {
        this.runs = runs;
        this.scores = scores;
        this.scoring = new Scoring(props.effectiveWeights());
        this.clock = clock;
    }

    public Scoring scoring() {
        return scoring;
    }

    @Transactional
    public Scoring.DayScore recompute(String datasetId, LocalDate day) {
        var from = day.atStartOfDay().toInstant(ZoneOffset.UTC);
        var to = day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        List<Scoring.RuleRun> dayRuns = runs.activeRuleRuns(datasetId, from, to);
        Scoring.DayScore s = scoring.score(dayRuns);
        scores.upsert(datasetId, day, s.dimensions(), s.overall(), s.checksRun(), s.checksPassed(), clock.instant());
        return s;
    }

    /** Mean of the last 30 daily overall scores. */
    public Double score30d(String datasetId) {
        return Scoring.mean(scores.latest(datasetId, 30).stream().map(ScoreRepository.ScoreRow::overall).toList());
    }
}
