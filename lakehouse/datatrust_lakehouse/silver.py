"""Silver: standardised check results linked to dataset ids (no samples), and the latest portal entities."""
from __future__ import annotations

from pyspark.sql import DataFrame, Window
from pyspark.sql import functions as F
from pyspark.sql import types as T

from .bronze import latest_snapshot

S, L, D, B, TS, DT, I = (T.StringType(), T.LongType(), T.DoubleType(), T.BooleanType(), T.TimestampType(),
                         T.DateType(), T.IntegerType())


def _schema(*fields: tuple[str, T.DataType]) -> T.StructType:
    return T.StructType([T.StructField(n, t) for n, t in fields])


# Portal column subsets used by the lakehouse (CONTRACT section 5). Extra columns are ignored.
ENTITY_SCHEMAS: dict[str, T.StructType] = {
    "dataset_profile": _schema(
        ("id", S), ("purview_guid", S), ("qualified_name", S), ("name", S), ("description", S), ("domain_code", S),
        ("owner_person_id", S), ("steward_person_id", S), ("owner_team", S), ("source_system", S), ("layer", S),
        ("asset_type", S), ("classification", S), ("row_count", L), ("last_load_at", TS),
        ("freshness_sla_hours", D), ("certification_status", S), ("certified_at", TS), ("certified_by", S),
        ("certification_expires_at", TS), ("updated_at", TS)),
    "data_issue": _schema(
        ("id", S), ("title", S), ("dataset_id", S), ("severity", S), ("status", S), ("owner_person_id", S),
        ("assignee_person_id", S), ("created_by", S), ("created_at", TS), ("sla_due_at", TS), ("resolved_at", TS),
        ("origin", S), ("check_run_id", L), ("servicenow_ref", S)),
    "certification_event": _schema(
        ("dataset_id", S), ("at", TS), ("event", S), ("actor", S), ("reason", S), ("score_30d", D)),
    "quality_rule": _schema(
        ("id", S), ("rule_key", S), ("version", I), ("dataset_id", S), ("name", S), ("dimension", S),
        ("severity", S), ("expectation_type", S), ("git_path", S), ("git_commit", S), ("reviewed_by", S),
        ("active", B), ("blocks_publication", B)),
    "quality_score": _schema(
        ("dataset_id", S), ("score_date", DT), ("completeness", D), ("accuracy", D), ("timeliness", D),
        ("uniqueness", D), ("validity", D), ("overall", D), ("checks_run", I), ("checks_passed", I),
        ("calculated_at", TS)),
    "domain": _schema(("code", S), ("name", S), ("owner_person_id", S), ("score_target", D)),
    "person": _schema(("id", S), ("display_name", S), ("team", S)),
}


def entity(snapshot: DataFrame | None, name: str, spark=None) -> DataFrame | None:
    """Current rows of one portal entity from bronze.portal_snapshot (latest change per id, deletes dropped)."""
    if snapshot is None:
        return None
    schema = ENTITY_SCHEMAS[name]
    latest = latest_snapshot(snapshot.where(F.col("entity") == name)).where("op = 'U'")
    parsed = latest.select(F.from_json("payload_json", schema).alias("p"), F.col("snapshot_at").alias("_snapshot_at"))
    return parsed.select("p.*", "_snapshot_at")


def score_expr(status: str = "status", failed: str = "failed_row_count", total: str = "total_row_count"):
    """CONTRACT section 6: 100 if PASSED; FAILED with counts -> max(0, 100*(1-failed/total)); else 0."""
    return (F.when(F.col(status) == "PASSED", F.lit(100.0))
             .when((F.col(status) == "FAILED") & F.col(failed).isNotNull() & (F.col(total) > 0),
                   F.greatest(F.lit(0.0), F.lit(100.0) * (F.lit(1.0) - F.col(failed) / F.col(total))))
             .otherwise(F.lit(0.0)))


def standardise_check_results(bronze: DataFrame, datasets: DataFrame | None) -> DataFrame:
    """silver.check_result: one row per (run_id, rule_key), linked to dataset_id, check_score recomputed."""
    w = Window.partitionBy("run_id", "rule_key").orderBy(F.col("_ingested_at").desc())
    df = bronze.withColumn("_rn", F.row_number().over(w)).where("_rn = 1").drop("_rn")
    df = df.withColumn("status", F.when(F.col("status").isin("PASSED", "FAILED", "ERROR"), F.col("status"))
                       .otherwise(F.lit("ERROR")))
    if datasets is not None:
        link = datasets.select(F.col("qualified_name").alias("dataset"), F.col("id").alias("dataset_id"))
        df = df.join(F.broadcast(link), "dataset", "left")
    else:
        df = df.withColumn("dataset_id", F.lit(None).cast("string"))
    return df.select(
        "run_id", "rule_key", "rule_version", "rule_name", F.col("dataset").alias("dataset_qualified_name"),
        "dataset_id", "dimension", "severity", "expectation_type", "blocks_publication", "status",
        "started_at", "finished_at", F.to_date("finished_at").alias("check_date"),
        "observed_value", "expected_value", "failed_row_count", "total_row_count", "result_text",
        score_expr().alias("check_score"), (F.col("sample_row_count") > 0).alias("had_failure_sample"),
        "git_commit", "engine_mode", "posted", "_ingested_at",
    )
