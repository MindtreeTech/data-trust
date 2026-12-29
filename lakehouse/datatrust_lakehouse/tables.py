"""Where the Delta tables live, and the thin read/write/retention layer around them.

local      : path-based Delta tables at ${LAKE_ROOT}/<layer>/tables/<table>   (e.g. /data/lake/gold/tables/fact_check_run)
databricks : Unity Catalog managed tables <catalog>.<layer>.<table>            (e.g. dt_dev.gold.fact_check_run)
"""
from __future__ import annotations

import logging
import os

from .config import BRONZE_RETENTION_DAYS, VACUUM_RETAIN_HOURS, Settings

log = logging.getLogger(__name__)

LAYERS = ("bronze", "silver", "gold")

# Delta properties for every table: keep the transaction log for 2 years (time travel / audit for Bronze),
# remove deleted data files after 7 days.
TABLE_PROPERTIES = {
    "delta.logRetentionDuration": f"interval {BRONZE_RETENTION_DAYS} days",
    "delta.deletedFileRetentionDuration": "interval 7 days",
}


class Lake:
    def __init__(self, spark, settings: Settings):
        self.spark = spark
        self.s = settings
        self.uc = settings.mode == "databricks"

    # -------------------------------------------------------------- naming
    def path(self, layer: str, table: str) -> str:
        return f"{self.s.lake_root}/{layer}/tables/{table}"

    def name(self, layer: str, table: str) -> str:
        return f"{self.s.catalog}.{layer}.{table}" if self.uc else f"delta.`{self.path(layer, table)}`"

    def landing_check_results(self) -> str:
        return f"{self.s.lake_root}/bronze/check_results"

    # -------------------------------------------------------------- io
    def ensure_schemas(self) -> None:
        if self.uc:  # pragma: no cover
            for layer in LAYERS:
                self.spark.sql(f"CREATE SCHEMA IF NOT EXISTS {self.s.catalog}.{layer}")

    def exists(self, layer: str, table: str) -> bool:
        if self.uc:  # pragma: no cover
            return self.spark.catalog.tableExists(f"{self.s.catalog}.{layer}.{table}")
        from delta.tables import DeltaTable  # noqa: PLC0415
        return DeltaTable.isDeltaTable(self.spark, self.path(layer, table))

    def read(self, layer: str, table: str):
        if not self.exists(layer, table):
            return None
        if self.uc:  # pragma: no cover
            return self.spark.read.table(self.name(layer, table))
        return self.spark.read.format("delta").load(self.path(layer, table))

    def write(self, df, layer: str, table: str, mode: str = "overwrite", partition_by: list[str] | None = None) -> None:
        created = not self.exists(layer, table)
        w = df.write.format("delta").mode(mode)
        if mode == "overwrite":
            w = w.option("overwriteSchema", "true")
        if partition_by:
            w = w.partitionBy(*partition_by)
        if self.uc:  # pragma: no cover
            w.saveAsTable(self.name(layer, table))
        else:
            w.save(self.path(layer, table))
        if created:
            self.set_properties(layer, table)

    def set_properties(self, layer: str, table: str) -> None:
        # Bronze is append-only by convention (ingest only appends); delta.appendOnly is not set because the
        # 2-year retention step deletes expired rows.
        props_sql = ", ".join(f"'{k}' = '{v}'" for k, v in TABLE_PROPERTIES.items())
        self.spark.sql(f"ALTER TABLE {self.name(layer, table)} SET TBLPROPERTIES ({props_sql})")

    # -------------------------------------------------------------- retention
    def apply_retention(self, now_sql: str = "current_timestamp()") -> None:
        """Bronze rows older than 2 years are deleted; every table is vacuumed (7 days)."""
        for table, col in (("check_results", "_ingested_at"), ("portal_snapshot", "snapshot_at")):
            if self.exists("bronze", table):
                self.spark.sql(f"DELETE FROM {self.name('bronze', table)} "
                               f"WHERE {col} < {now_sql} - INTERVAL {BRONZE_RETENTION_DAYS} DAYS")
        for layer in LAYERS:
            for table in self.list_tables(layer):
                self.spark.sql(f"VACUUM {self.name(layer, table)} RETAIN {VACUUM_RETAIN_HOURS} HOURS")

    def list_tables(self, layer: str) -> list[str]:
        if self.uc:  # pragma: no cover
            return [r.tableName for r in self.spark.sql(f"SHOW TABLES IN {self.s.catalog}.{layer}").collect()]
        base = os.path.join(self.s.lake_root, layer, "tables")
        if not os.path.isdir(base):
            return []
        return sorted(d for d in os.listdir(base) if os.path.isdir(os.path.join(base, d, "_delta_log")))
