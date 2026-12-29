"""Bronze (append-only, 2-year retention):

* bronze.check_results   - engine JSONL (${LAKE_ROOT}/bronze/check_results/run_date=*/<runId>.jsonl), parsed and typed.
                           Failure samples are NOT copied (only their row count): samples expire after 30 days
                           (design section 10) while Bronze is kept for 2 years; the landing JSONL files are purged
                           after 30 days by the retention step.
* bronze.portal_snapshot - read-only snapshot of portal tables from Azure SQL / SQL Server (user dt_lake), stored as
                           change rows (entity, entity_id, op U|D, payload_json, payload_hash) so the table stays
                           append-only without copying unchanged rows every run.
"""
from __future__ import annotations

from pyspark.sql import DataFrame, Window
from pyspark.sql import functions as F
from pyspark.sql import types as T

from .sparkutil import ts_lit

CHECK_RESULT_JSON = T.StructType([
    T.StructField("runId", T.StringType()),
    T.StructField("ruleKey", T.StringType()),
    T.StructField("ruleVersion", T.LongType()),
    T.StructField("dataset", T.StringType()),
    T.StructField("startedAt", T.StringType()),
    T.StructField("finishedAt", T.StringType()),
    T.StructField("status", T.StringType()),
    T.StructField("observedValue", T.StringType()),
    T.StructField("expectedValue", T.StringType()),
    T.StructField("failedRowCount", T.LongType()),
    T.StructField("totalRowCount", T.LongType()),
    T.StructField("resultText", T.StringType()),
    T.StructField("maskedSample", T.ArrayType(T.MapType(T.StringType(), T.StringType()))),
    T.StructField("ruleName", T.StringType()),
    T.StructField("dimension", T.StringType()),
    T.StructField("severity", T.StringType()),
    T.StructField("expectationType", T.StringType()),
    T.StructField("blocksPublication", T.BooleanType()),
    T.StructField("checkScore", T.DoubleType()),
    T.StructField("gitPath", T.StringType()),
    T.StructField("gitCommit", T.StringType()),
    T.StructField("engineMode", T.StringType()),
    T.StructField("posted", T.BooleanType()),
])

CHECK_RESULT_KEYS = ["run_id", "rule_key"]

# Portal tables pulled read-only (CONTRACT section 5) and the column that identifies a row.
PORTAL_ENTITIES = {
    "dataset_profile": "id",
    "data_issue": "id",
    "certification_event": None,    # no single id column: identity = dataset_id|at|event
    "quality_rule": "id",
    "quality_score": None,          # identity = dataset_id|score_date
    "domain": "code",
    "person": "id",
}
ENTITY_KEY_COLUMNS = {
    "certification_event": ["dataset_id", "at", "event"],
    "quality_score": ["dataset_id", "score_date"],
}
PERSON_COLUMNS = ["id", "display_name", "team"]   # no email / entra_oid in the lake


def _ts(col: str):
    return F.to_timestamp(F.col(col))


def parse_check_results(lines: DataFrame, ingested_at) -> DataFrame:
    """lines: columns `value` (one JSON line) and `source_file`. Returns typed Bronze rows; unparseable lines dropped."""
    j = lines.select(F.from_json("value", CHECK_RESULT_JSON).alias("j"), F.col("source_file"))
    out = j.select(
        F.col("j.runId").alias("run_id"),
        F.col("j.ruleKey").alias("rule_key"),
        F.col("j.ruleVersion").alias("rule_version"),
        F.col("j.dataset").alias("dataset"),
        _ts("j.startedAt").alias("started_at"),
        _ts("j.finishedAt").alias("finished_at"),
        F.upper("j.status").alias("status"),
        F.col("j.observedValue").alias("observed_value"),
        F.col("j.expectedValue").alias("expected_value"),
        F.col("j.failedRowCount").alias("failed_row_count"),
        F.col("j.totalRowCount").alias("total_row_count"),
        F.col("j.resultText").alias("result_text"),
        F.coalesce(F.size("j.maskedSample"), F.lit(0)).cast("int").alias("sample_row_count"),
        F.col("j.ruleName").alias("rule_name"),
        F.upper("j.dimension").alias("dimension"),
        F.upper("j.severity").alias("severity"),
        F.col("j.expectationType").alias("expectation_type"),
        F.coalesce("j.blocksPublication", F.lit(False)).alias("blocks_publication"),
        F.col("j.checkScore").alias("engine_check_score"),
        F.col("j.gitPath").alias("git_path"),
        F.col("j.gitCommit").alias("git_commit"),
        F.col("j.engineMode").alias("engine_mode"),
        F.col("j.posted").alias("posted"),
        F.col("source_file").alias("_source_file"),
        ts_lit(ingested_at).alias("_ingested_at"),
    )
    out = out.where(F.col("run_id").isNotNull() & F.col("rule_key").isNotNull() & F.col("finished_at").isNotNull())
    out = out.withColumn("run_date", F.to_date("finished_at"))
    # A file can be re-read (same runId): keep one row per result.
    return out.dropDuplicates(CHECK_RESULT_KEYS)


def new_rows(incoming: DataFrame, existing: DataFrame | None, keys: list[str]) -> DataFrame:
    """Rows of `incoming` whose keys are not in `existing` (append-only, idempotent ingest)."""
    if existing is None:
        return incoming
    return incoming.join(existing.select(*keys).distinct(), on=keys, how="left_anti")


def entity_id_column(entity: str):
    id_col = PORTAL_ENTITIES[entity]
    if id_col:
        return F.col(id_col).cast("string")
    return F.concat_ws("|", *[F.col(c).cast("string") for c in ENTITY_KEY_COLUMNS[entity]])


def snapshot_rows(table: DataFrame, entity: str) -> DataFrame:
    """A portal table as (entity, entity_id, payload_json, payload_hash)."""
    if entity == "person":
        table = table.select(*[c for c in PERSON_COLUMNS if c in table.columns])
    cols = sorted(table.columns)
    payload = F.to_json(F.struct(*[F.col(c) for c in cols]))
    return table.select(
        F.lit(entity).alias("entity"),
        entity_id_column(entity).alias("entity_id"),
        payload.alias("payload_json"),
    ).withColumn("payload_hash", F.sha2("payload_json", 256))


def latest_snapshot(snapshot: DataFrame) -> DataFrame:
    """Latest change row per (entity, entity_id), including deletes."""
    w = Window.partitionBy("entity", "entity_id").orderBy(F.col("snapshot_at").desc(), F.col("op").asc())
    return snapshot.withColumn("_rn", F.row_number().over(w)).where("_rn = 1").drop("_rn")


def snapshot_changes(current: DataFrame, existing_snapshot: DataFrame | None, entity: str, snapshot_at) -> DataFrame:
    """Change rows to append for one entity: new/changed rows (op U) and rows gone from the portal (op D)."""
    ts = ts_lit(snapshot_at)
    cur = current.select("entity", "entity_id", "payload_json", "payload_hash")
    if existing_snapshot is None:
        return cur.select(ts.alias("snapshot_at"), "entity", "entity_id", F.lit("U").alias("op"),
                          "payload_json", "payload_hash")
    live = latest_snapshot(existing_snapshot.where(F.col("entity") == entity)).where("op = 'U'")
    upserts = cur.join(live.select("entity_id", F.col("payload_hash").alias("_old")), "entity_id", "left") \
        .where(F.col("_old").isNull() | (F.col("_old") != F.col("payload_hash"))) \
        .select(ts.alias("snapshot_at"), "entity", "entity_id", F.lit("U").alias("op"), "payload_json", "payload_hash")
    deletes = live.join(cur.select("entity_id"), "entity_id", "left_anti").select(
        ts.alias("snapshot_at"), "entity", "entity_id", F.lit("D").alias("op"),
        F.lit(None).cast("string").alias("payload_json"), F.lit(None).cast("string").alias("payload_hash"))
    return upserts.unionByName(deletes)
