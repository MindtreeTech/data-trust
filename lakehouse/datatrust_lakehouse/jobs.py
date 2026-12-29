"""Bronze -> Silver -> Gold -> platform checks -> retention, as one job (or stage by stage)."""
from __future__ import annotations

import logging
import os
import shutil
from datetime import datetime, timedelta, timezone

from pyspark.sql import functions as F

from . import bronze, gold, platform_checks, silver
from .config import LANDING_SAMPLE_RETENTION_DAYS, Settings
from .tables import Lake

log = logging.getLogger(__name__)

STAGES = ("bronze", "silver", "gold", "checks")
SQL_SCOPE = "https://database.windows.net/.default"


def utcnow() -> datetime:
    return datetime.now(timezone.utc).replace(tzinfo=None)


# ------------------------------------------------------------------------------------------------ bronze
def ingest_check_results(spark, lake: Lake, now: datetime) -> None:
    landing = lake.landing_check_results()
    if lake.s.mode == "local" and not os.path.isdir(landing):
        log.info("no engine results yet at %s", landing)
        return
    try:
        lines = (spark.read.option("recursiveFileLookup", "true").option("pathGlobFilter", "*.jsonl").text(landing)
                 .select("value", F.col("_metadata.file_path").alias("source_file")))
    except Exception as exc:  # noqa: BLE001 - empty / missing landing folder on Databricks
        log.info("no engine results readable at %s: %s", landing, exc)
        return
    parsed = bronze.parse_check_results(lines, now)
    new = bronze.new_rows(parsed, lake.read("bronze", "check_results"), bronze.CHECK_RESULT_KEYS).localCheckpoint()
    n = new.count()
    if n:
        lake.write(new, "bronze", "check_results", mode="append", partition_by=["run_date"])
    log.info("bronze.check_results: +%d rows", n)


def _sql_access_token(s: Settings) -> str:  # pragma: no cover - Databricks only
    """Unity Catalog service credential (managed identity) -> Entra token for Azure SQL."""
    from pyspark.dbutils import DBUtils  # noqa: PLC0415
    from pyspark.sql import SparkSession  # noqa: PLC0415
    dbutils = DBUtils(SparkSession.builder.getOrCreate())
    credential = dbutils.credentials.getServiceCredentialsProvider(s.service_credential)
    return credential.get_token(SQL_SCOPE).token


def read_portal_table(spark, s: Settings, table: str):
    reader = (spark.read.format("jdbc").option("url", s.jdbc_url()).option("dbtable", f"dt.{table}")
              .option("driver", "com.microsoft.sqlserver.jdbc.SQLServerDriver"))
    if s.db_auth == "sql":
        reader = reader.option("user", s.db_user).option("password", s.db_password)
    elif s.db_auth == "service-credential":  # pragma: no cover
        reader = reader.option("accessToken", _sql_access_token(s))
    return reader.load()


def snapshot_portal(spark, lake: Lake, now: datetime) -> None:
    existing = lake.read("bronze", "portal_snapshot")
    changes = None
    for entity in bronze.PORTAL_ENTITIES:
        try:
            table = read_portal_table(spark, lake.s, entity)
        except Exception as exc:  # noqa: BLE001 - backend not migrated yet, or no access
            log.warning("portal table dt.%s not readable: %s", entity, str(exc).splitlines()[0][:300])
            continue
        part = bronze.snapshot_changes(bronze.snapshot_rows(table, entity), existing, entity, now)
        changes = part if changes is None else changes.unionByName(part)
    if changes is None:
        return
    changes = changes.localCheckpoint()
    n = changes.count()
    if n:
        lake.write(changes, "bronze", "portal_snapshot", mode="append", partition_by=["entity"])
    log.info("bronze.portal_snapshot: +%d change rows", n)


# ------------------------------------------------------------------------------------------------ silver
def build_silver(spark, lake: Lake) -> None:
    snap = lake.read("bronze", "portal_snapshot")
    entities = {}
    for name in silver.ENTITY_SCHEMAS:
        df = silver.entity(snap, name)
        if df is not None:
            df = df.localCheckpoint()
            lake.write(df, "silver", name)
            entities[name] = df
    results = lake.read("bronze", "check_results")
    if results is not None:
        lake.write(silver.standardise_check_results(results, entities.get("dataset_profile")).localCheckpoint(),
                   "silver", "check_result", partition_by=["check_date"])


# ------------------------------------------------------------------------------------------------ gold
def build_gold(spark, lake: Lake, now: datetime) -> None:
    s = lake.s
    results = lake.read("silver", "check_result")
    rules = lake.read("silver", "quality_rule")
    if results is not None:
        lake.write(gold.fact_check_run(results), "gold", "fact_check_run", partition_by=["date_key"])
        active = rules.where("active") if rules is not None else None
        lake.write(gold.fact_dataset_score(results, active), "gold", "fact_dataset_score")
        lake.write(gold.dim_rule(rules, results), "gold", "dim_rule")
    elif rules is not None:
        lake.write(gold.dim_rule(rules, None), "gold", "dim_rule")
    issues = lake.read("silver", "data_issue")
    if issues is not None:
        lake.write(gold.fact_data_issue(issues, now), "gold", "fact_data_issue")
    events = lake.read("silver", "certification_event")
    if events is not None:
        lake.write(gold.fact_certification(events), "gold", "fact_certification")
    datasets = lake.read("silver", "dataset_profile")
    if datasets is not None:
        current = lake.read("gold", "dim_dataset")
        dim = gold.scd2_dim_dataset(current, datasets, now).localCheckpoint()
        lake.write(dim, "gold", "dim_dataset")
    persons = lake.read("silver", "person")
    if persons is not None:
        lake.write(gold.dim_owner(persons), "gold", "dim_owner")
    domains = lake.read("silver", "domain")
    if domains is not None:
        lake.write(gold.dim_domain(domains), "gold", "dim_domain")
    lake.write(gold.dim_date(spark, s.dim_date_start, s.dim_date_end), "gold", "dim_date")


def run_platform_checks(spark, lake: Lake, now: datetime) -> None:
    s = lake.s
    df = platform_checks.all_checks(
        spark, lake.read("silver", "dataset_profile"), lake.read("silver", "quality_rule"),
        lake.read("silver", "check_result"), lake.read("gold", "fact_dataset_score"),
        lake.read("silver", "quality_score"), now, s.freshness_window_hours, s.consistency_tolerance)
    df = df.localCheckpoint()
    lake.write(df, "gold", "platform_checks", mode="append")
    for r in df.collect():
        (log.info if r["status"] == "PASSED" else log.warning)("platform check %s: %s (%s)", r["check_name"],
                                                              r["status"], r["detail"])


# ------------------------------------------------------------------------------------------------ retention
def purge_landing(lake: Lake, now: datetime) -> int:
    """Engine JSONL files carry masked failure samples: delete run_date folders older than 30 days (already in Bronze)."""
    if lake.s.mode != "local":  # pragma: no cover - Azure: storage lifecycle policy on the landing path
        return 0
    landing = lake.landing_check_results()
    if not os.path.isdir(landing):
        return 0
    cutoff = (now - timedelta(days=LANDING_SAMPLE_RETENTION_DAYS)).date().isoformat()
    removed = 0
    for d in sorted(os.listdir(landing)):
        if d.startswith("run_date=") and d[len("run_date="):] < cutoff:
            shutil.rmtree(os.path.join(landing, d), ignore_errors=True)
            removed += 1
    return removed


def run_retention(spark, lake: Lake, now: datetime) -> None:
    removed = purge_landing(lake, now)
    lake.apply_retention()
    log.info("retention done (landing folders removed: %d)", removed)


def run(spark, s: Settings, stages=STAGES, retention: bool = False, now: datetime | None = None) -> None:
    now = now or utcnow()
    lake = Lake(spark, s)
    lake.ensure_schemas()
    if "bronze" in stages:
        ingest_check_results(spark, lake, now)
        snapshot_portal(spark, lake, now)
    if "silver" in stages:
        build_silver(spark, lake)
    if "gold" in stages:
        build_gold(spark, lake, now)
    if "checks" in stages:
        run_platform_checks(spark, lake, now)
    if retention:
        run_retention(spark, lake, now)
