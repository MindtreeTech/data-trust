"""Data quality on the platform itself (design section 6, CONTRACT section 8) -> gold.platform_checks.

* coverage    - every certified dataset has an active CRITICAL rule            (on failure: suspend certification)
* freshness   - the quality engine produced results within the expected window (on failure: alert the data engineer)
* consistency - Gold daily scores reconcile with dt.quality_score within 0.5  (on failure: report to the data office)
"""
from __future__ import annotations

from datetime import datetime, timedelta

from pyspark.sql import DataFrame
from pyspark.sql import functions as F

from .sparkutil import ts_lit

COLUMNS = ["check_name", "checked_at", "status", "observed", "expected", "detail", "on_failure"]


def _row(spark, check: str, now: datetime, status_ok: F.Column, observed: F.Column, expected: str,
         detail: F.Column, on_failure: str, source: DataFrame | None = None) -> DataFrame:
    base = source if source is not None else spark.range(1)
    return base.select(
        F.lit(check).alias("check_name"), ts_lit(now).alias("checked_at"),
        F.when(status_ok, F.lit("PASSED")).otherwise(F.lit("FAILED")).alias("status"),
        observed.cast("string").alias("observed"), F.lit(expected).alias("expected"),
        detail.cast("string").alias("detail"), F.lit(on_failure).alias("on_failure"))


def coverage(spark, datasets: DataFrame, rules: DataFrame, now: datetime) -> DataFrame:
    certified = datasets.where(F.col("certification_status") == "CERTIFIED").select("id", "qualified_name")
    covered = rules.where(F.col("active") & (F.col("severity") == "CRITICAL")).select(F.col("dataset_id").alias("id"))
    missing = certified.join(covered.distinct(), "id", "left_anti")
    agg = missing.agg(F.count("*").alias("n"), F.sort_array(F.collect_list("qualified_name")).alias("names"))
    return _row(spark, "coverage", now, F.col("n") == 0, F.col("n"), "0",
                F.when(F.col("n") == 0, F.lit("Every certified dataset has an active critical rule"))
                 .otherwise(F.concat(F.lit("Certified without an active critical rule: "),
                                     F.concat_ws(", ", F.slice("names", 1, 20)))),
                "Suspend certification", agg)


def freshness(spark, silver: DataFrame | None, now: datetime, window_hours: float) -> DataFrame:
    if silver is None:
        return _row(spark, "freshness", now, F.lit(False), F.lit(None), f"<= {window_hours:g} h",
                    F.lit("No check results in the lake yet"), "Alert the data engineer")
    cutoff = ts_lit(now - timedelta(hours=window_hours))
    agg = silver.agg(F.max("finished_at").alias("latest"))
    age_h = (F.unix_seconds(ts_lit(now)) - F.unix_seconds("latest")) / 3600.0
    return _row(spark, "freshness", now, F.col("latest").isNotNull() & (F.col("latest") >= cutoff),
                F.round(age_h, 2), f"<= {window_hours:g} h",
                F.concat(F.lit("Latest check result at "), F.coalesce(F.col("latest").cast("string"), F.lit("never"))),
                "Alert the data engineer", agg)


def consistency(spark, gold_scores: DataFrame, portal_scores: DataFrame | None, now: datetime,
                tolerance: float = 0.5) -> DataFrame:
    if portal_scores is None:
        return _row(spark, "consistency", now, F.lit(False), F.lit(None), f"<= {tolerance:g} points",
                    F.lit("dt.quality_score snapshot not available"), "Report to the data office")
    g = gold_scores.where(F.col("dataset_id").isNotNull() & F.col("overall").isNotNull()) \
        .select("dataset_id", "score_date", F.col("overall").alias("gold"), "dataset_qualified_name")
    p = portal_scores.select("dataset_id", "score_date", F.col("overall").alias("portal"))
    j = g.join(p, ["dataset_id", "score_date"], "inner").withColumn("diff", F.abs(F.col("gold") - F.col("portal")))
    bad = j.where(F.col("diff") > tolerance)
    agg = j.agg(F.count("*").alias("compared")).crossJoin(bad.agg(
        F.count("*").alias("n"), F.max("diff").alias("max_diff"),
        F.sort_array(F.collect_list(F.concat_ws("@", "dataset_qualified_name", F.col("score_date").cast("string"))))
         .alias("items")))
    return _row(spark, "consistency", now, F.col("n") == 0, F.col("n"), "0",
                F.when(F.col("n") == 0, F.concat(F.lit("Compared "), F.col("compared"),
                                                 F.lit(" dataset-days, all within "), F.lit(f"{tolerance:g}")))
                 .otherwise(F.concat(F.col("n"), F.lit(" of "), F.col("compared"),
                                     F.lit(" dataset-days differ (max "), F.round("max_diff", 2), F.lit("): "),
                                     F.concat_ws(", ", F.slice("items", 1, 10)))),
                "Report to the data office", agg)


def all_checks(spark, datasets, rules, silver, gold_scores, portal_scores, now: datetime, window_hours: float,
               tolerance: float) -> DataFrame:
    parts = [freshness(spark, silver, now, window_hours)]
    if datasets is not None and rules is not None:
        parts.append(coverage(spark, datasets, rules, now))
    else:
        parts.append(_row(spark, "coverage", now, F.lit(False), F.lit(None), "0",
                          F.lit("Portal datasets or rules snapshot not available"), "Suspend certification"))
    if gold_scores is not None:
        parts.append(consistency(spark, gold_scores, portal_scores, now, tolerance))
    out = parts[0]
    for p in parts[1:]:
        out = out.unionByName(p)
    return out
