"""Gold reporting model (design section 6, CONTRACT section 8): facts and dimensions for Power BI."""
from __future__ import annotations

from datetime import datetime

from pyspark.sql import DataFrame, Window
from pyspark.sql import functions as F

from .config import DIMENSIONS, WEIGHTS
from .sparkutil import ts_lit

SCD2_TRACKED = ["qualified_name", "name", "domain_code", "owner_person_id", "steward_person_id", "owner_team",
                "source_system", "layer", "asset_type", "classification", "certification_status",
                "freshness_sla_hours"]
CLOSED_STATUSES = ("RESOLVED", "CLOSED")


def date_key(col) -> F.Column:
    return F.date_format(col, "yyyyMMdd").cast("int")


# ------------------------------------------------------------------------------------------------ facts
def fact_check_run(silver: DataFrame) -> DataFrame:
    """One row per check execution."""
    return silver.select(
        date_key("finished_at").alias("date_key"), "run_id", "rule_key", "rule_version", "dataset_id",
        "dataset_qualified_name", "dimension", "severity", "status", "check_score", "failed_row_count",
        "total_row_count", "observed_value", "expected_value", "result_text", "blocks_publication",
        "started_at", "finished_at",
        ((F.unix_millis("finished_at") - F.unix_millis("started_at")) / 1000.0).alias("duration_seconds"),
    )


def fact_dataset_score(silver: DataFrame, active_rule_keys: DataFrame | None = None) -> DataFrame:
    """One row per dataset per day (CONTRACT section 6 'Scoring'):
    dimension score = mean check_score of the latest run of each (active) rule that day;
    overall = sum(weight x dimension score) / sum(weights of dimensions that have checks)."""
    runs = silver.withColumn("score_date", F.to_date("finished_at"))
    keys = ["dataset_qualified_name", "score_date"]
    counts = runs.groupBy(*keys).agg(
        F.max("dataset_id").alias("dataset_id"),
        F.count("*").alias("checks_run"),
        F.sum(F.when(F.col("status") == "PASSED", 1).otherwise(0)).cast("int").alias("checks_passed"),
    )
    w = Window.partitionBy("dataset_qualified_name", "rule_key", "score_date").orderBy(
        F.col("finished_at").desc(), F.col("run_id").desc())
    latest = runs.withColumn("_rn", F.row_number().over(w)).where("_rn = 1")
    if active_rule_keys is not None:
        latest = latest.join(F.broadcast(active_rule_keys.select("rule_key").distinct()), "rule_key", "inner")
    dims = latest.groupBy(*keys).agg(*[
        F.avg(F.when(F.col("dimension") == d, F.col("check_score"))).alias(d.lower()) for d in DIMENSIONS
    ])
    num = sum((F.coalesce(F.col(d.lower()) * F.lit(float(w_)), F.lit(0.0)) for d, w_ in WEIGHTS.items()), F.lit(0.0))
    den = sum((F.when(F.col(d.lower()).isNotNull(), F.lit(float(w_))).otherwise(F.lit(0.0))
               for d, w_ in WEIGHTS.items()), F.lit(0.0))
    scored = dims.withColumn("overall", F.when(den > 0, num / den))
    out = counts.join(scored, keys, "left")
    return out.select(
        date_key("score_date").alias("date_key"), "score_date", "dataset_id", "dataset_qualified_name",
        *[d.lower() for d in DIMENSIONS], "overall", "checks_run", "checks_passed",
    )


def fact_data_issue(issues: DataFrame, now: datetime) -> DataFrame:
    """One row per issue, including resolution time (hours, calendar) and SLA state at `now`."""
    ts_now = ts_lit(now)
    is_open = ~F.col("status").isin(*CLOSED_STATUSES)
    end = F.when(is_open, ts_now).otherwise(F.coalesce("resolved_at", ts_now))
    return issues.select(
        F.col("id").alias("issue_id"), date_key("created_at").alias("created_date_key"),
        date_key("resolved_at").alias("resolved_date_key"), "dataset_id", "severity", "status", "origin",
        F.col("owner_person_id"), F.col("assignee_person_id"), "created_at", "sla_due_at", "resolved_at",
        F.when(~is_open & F.col("resolved_at").isNotNull(),
               (F.unix_seconds("resolved_at") - F.unix_seconds("created_at")) / 3600.0).alias("resolution_hours"),
        is_open.alias("is_open"),
        (F.col("sla_due_at").isNotNull() & (end > F.col("sla_due_at"))).alias("past_sla"),
        F.col("servicenow_ref"),
    )


def fact_certification(events: DataFrame) -> DataFrame:
    """One row per certification decision / event."""
    return events.select(date_key("at").alias("date_key"), "dataset_id", F.col("at").alias("event_at"), "event",
                         "actor", "reason", "score_30d")


# ------------------------------------------------------------------------------------------------ dimensions
def dim_date(spark, start: str, end: str) -> DataFrame:
    df = spark.sql(f"SELECT explode(sequence(DATE'{start}', DATE'{end}', INTERVAL 1 DAY)) AS date")
    return df.select(
        date_key("date").alias("date_key"), "date", F.year("date").alias("year"), F.quarter("date").alias("quarter"),
        F.month("date").alias("month"), F.date_format("date", "MMMM").alias("month_name"),
        F.date_format("date", "yyyy-MM").alias("year_month"), F.weekofyear("date").alias("iso_week"),
        F.dayofweek("date").alias("day_of_week"), F.date_format("date", "EEEE").alias("day_name"),
        F.dayofweek("date").isin(1, 7).alias("is_weekend"),
    )


def _row_hash(cols: list[str]) -> F.Column:
    return F.sha2(F.concat_ws("||", *[F.coalesce(F.col(c).cast("string"), F.lit("<null>")) for c in cols]), 256)


DIM_DATASET_COLUMNS = ["dataset_sk", "dataset_id", *SCD2_TRACKED, "row_hash", "valid_from", "valid_to", "is_current"]


def scd2_dim_dataset(current: DataFrame | None, incoming: DataFrame, as_of: datetime) -> DataFrame:
    """dim_dataset as SCD type 2. A change in any tracked attribute closes the current row (valid_to = as_of) and
    opens a new one; datasets gone from the portal are closed; unchanged rows are kept as they are.
    Current rows have valid_to = NULL and is_current = true."""
    ts = ts_lit(as_of)
    inc = incoming.select(F.col("id").alias("dataset_id"), *[F.col(c) for c in SCD2_TRACKED]) \
        .withColumn("row_hash", _row_hash(SCD2_TRACKED))

    def open_rows(df: DataFrame) -> DataFrame:
        return df.select(
            F.xxhash64("dataset_id", ts).alias("dataset_sk"), "dataset_id", *SCD2_TRACKED, "row_hash",
            ts.alias("valid_from"), F.lit(None).cast("timestamp").alias("valid_to"), F.lit(True).alias("is_current"))

    if current is None:
        return open_rows(inc)
    history = current.where(~F.col("is_current")).select(*DIM_DATASET_COLUMNS)
    cur = current.where(F.col("is_current")).select(*DIM_DATASET_COLUMNS)
    joined = cur.alias("c").join(inc.alias("i"), F.col("c.dataset_id") == F.col("i.dataset_id"), "full_outer")
    unchanged = joined.where(F.col("c.row_hash") == F.col("i.row_hash")).select("c.*")
    to_close = joined.where(F.col("c.dataset_id").isNotNull() &
                            (F.col("i.dataset_id").isNull() | (F.col("c.row_hash") != F.col("i.row_hash")))) \
        .select("c.*").withColumn("valid_to", ts).withColumn("is_current", F.lit(False))
    to_open = joined.where(F.col("i.dataset_id").isNotNull() &
                           (F.col("c.dataset_id").isNull() | (F.col("c.row_hash") != F.col("i.row_hash")))) \
        .select("i.*")
    return history.unionByName(unchanged).unionByName(to_close.select(*DIM_DATASET_COLUMNS)) \
        .unionByName(open_rows(to_open))


def dim_rule(rules: DataFrame | None, silver: DataFrame) -> DataFrame:
    """All rule versions. From the portal snapshot when available, else derived from the check results."""
    if rules is not None:
        return rules.select(
            F.xxhash64("rule_key", "version").alias("rule_sk"), F.col("id").alias("rule_id"), "rule_key",
            F.col("version").cast("int").alias("rule_version"), "dataset_id", F.col("name").alias("rule_name"),
            "dimension", "severity", "expectation_type", "active", "blocks_publication", "git_path", "git_commit",
            "reviewed_by")
    w = Window.partitionBy("rule_key").orderBy(F.col("finished_at").desc())
    latest = silver.withColumn("_rn", F.row_number().over(w)).where("_rn = 1")
    return latest.select(
        F.xxhash64("rule_key", F.coalesce("rule_version", F.lit(0))).alias("rule_sk"),
        F.lit(None).cast("string").alias("rule_id"), "rule_key", F.col("rule_version").cast("int"), "dataset_id",
        "rule_name", "dimension", "severity", "expectation_type", F.lit(True).alias("active"), "blocks_publication",
        F.lit(None).cast("string").alias("git_path"), "git_commit", F.lit(None).cast("string").alias("reviewed_by"))


def dim_owner(persons: DataFrame) -> DataFrame:
    return persons.select(F.col("id").alias("owner_id"), F.col("display_name").alias("owner_name"),
                          F.col("team").alias("owner_team"))


def dim_domain(domains: DataFrame) -> DataFrame:
    return domains.select(F.col("code").alias("domain_code"), F.col("name").alias("domain_name"),
                          "owner_person_id", F.coalesce("score_target", F.lit(95.0)).alias("score_target"))
