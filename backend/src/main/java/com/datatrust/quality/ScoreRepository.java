package com.datatrust.quality;

import com.datatrust.common.Db;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code dt.quality_score}: calculated by the scoring service, never edited by users. */
@Repository
public class ScoreRepository {

    public record ScoreRow(String datasetId, LocalDate date, Double completeness, Double accuracy, Double timeliness,
            Double uniqueness, Double validity, Double overall, int checksRun, int checksPassed) {

        public Double dimension(Dimension d) {
            return switch (d) {
                case COMPLETENESS -> completeness;
                case ACCURACY -> accuracy;
                case TIMELINESS -> timeliness;
                case UNIQUENESS -> uniqueness;
                case VALIDITY -> validity;
            };
        }
    }

    private final JdbcClient jdbc;

    public ScoreRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(String datasetId, LocalDate date, Map<Dimension, Double> dims, Double overall, int run,
            int passed, Instant calculatedAt) {
        jdbc.sql("""
                MERGE dt.quality_score WITH (HOLDLOCK) AS t
                USING (SELECT :id AS dataset_id, :date AS score_date) AS s
                   ON t.dataset_id = s.dataset_id AND t.score_date = s.score_date
                WHEN MATCHED THEN UPDATE SET completeness = :c, accuracy = :a, timeliness = :t, uniqueness = :u,
                     validity = :v, overall = :o, checks_run = :run, checks_passed = :passed, calculated_at = :at
                WHEN NOT MATCHED THEN INSERT (dataset_id, score_date, completeness, accuracy, timeliness, uniqueness,
                     validity, overall, checks_run, checks_passed, calculated_at)
                     VALUES (:id, :date, :c, :a, :t, :u, :v, :o, :run, :passed, :at);""")
                .param("id", datasetId).param("date", date)
                .param("c", dec(dims.get(Dimension.COMPLETENESS)), java.sql.Types.DECIMAL)
                .param("a", dec(dims.get(Dimension.ACCURACY)), java.sql.Types.DECIMAL)
                .param("t", dec(dims.get(Dimension.TIMELINESS)), java.sql.Types.DECIMAL)
                .param("u", dec(dims.get(Dimension.UNIQUENESS)), java.sql.Types.DECIMAL)
                .param("v", dec(dims.get(Dimension.VALIDITY)), java.sql.Types.DECIMAL)
                .param("o", dec(overall), java.sql.Types.DECIMAL)
                .param("run", run).param("passed", passed).param("at", Db.ts(calculatedAt))
                .update();
    }

    public List<ScoreRow> history(String datasetId, LocalDate from) {
        return jdbc.sql("SELECT * FROM dt.quality_score WHERE dataset_id = :id AND score_date >= :from ORDER BY score_date")
                .param("id", datasetId).param("from", from).query((rs, i) -> row(rs)).list();
    }

    public List<ScoreRow> latest(String datasetId, int n) {
        return jdbc.sql("SELECT TOP (:n) * FROM dt.quality_score WHERE dataset_id = :id AND overall IS NOT NULL "
                        + "ORDER BY score_date DESC")
                .param("id", datasetId).param("n", n).query((rs, i) -> row(rs)).list();
    }

    /** Latest score row of every dataset in the given SQL scope (alias d = dt.dataset_profile). */
    public List<ScoreRow> latestForDatasets(String datasetWhere, Map<String, ?> params) {
        return jdbc.sql("""
                SELECT ls.* FROM dt.dataset_profile d
                CROSS APPLY (SELECT TOP 1 * FROM dt.quality_score q WHERE q.dataset_id = d.id AND q.overall IS NOT NULL
                             ORDER BY q.score_date DESC) ls
                WHERE """ + " " + datasetWhere)
                .params(params).query((rs, i) -> row(rs)).list();
    }

    /** Mean overall per date across the scoped datasets. */
    public List<Map.Entry<LocalDate, Double>> dailyMean(String datasetWhere, Map<String, ?> params, LocalDate from) {
        return jdbc.sql("""
                SELECT q.score_date, AVG(CAST(q.overall AS FLOAT)) AS score
                FROM dt.quality_score q JOIN dt.dataset_profile d ON d.id = q.dataset_id
                WHERE q.score_date >= :from AND q.overall IS NOT NULL AND """ + " " + datasetWhere + " " + """
                 GROUP BY q.score_date ORDER BY q.score_date""")
                .params(params).param("from", from)
                .query((rs, i) -> Map.entry(Db.date(rs, "score_date"), Db.round1(rs.getDouble("score"))))
                .list();
    }

    private static BigDecimal dec(Double v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    private static ScoreRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ScoreRow(rs.getString("dataset_id"), Db.date(rs, "score_date"), Db.dbl(rs, "completeness"),
                Db.dbl(rs, "accuracy"), Db.dbl(rs, "timeliness"), Db.dbl(rs, "uniqueness"), Db.dbl(rs, "validity"),
                Db.dbl(rs, "overall"), rs.getInt("checks_run"), rs.getInt("checks_passed"));
    }
}
