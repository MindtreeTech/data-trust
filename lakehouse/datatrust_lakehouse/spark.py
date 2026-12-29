"""Spark session with Delta Lake and the SQL Server JDBC driver.

Jars are downloaded at image build time (scripts/fetch_jars.py) so the container needs no network at run time.
On Databricks the cluster provides Delta and the SQL Server driver.
"""
from __future__ import annotations

import glob
import os

from .config import Settings, on_databricks

PACKAGES = ["io.delta:delta-spark_2.13:4.0.1", "com.microsoft.sqlserver:mssql-jdbc:12.10.1.jre11"]


def build_session(s: Settings, app_name: str = "datatrust-lakehouse"):
    from pyspark.sql import SparkSession  # noqa: PLC0415
    if on_databricks():  # pragma: no cover
        spark = SparkSession.builder.getOrCreate()
        spark.conf.set("spark.sql.session.timeZone", "UTC")
        return spark
    jars = sorted(glob.glob(os.path.join(s.jars_dir, "*.jar")))
    builder = (
        SparkSession.builder.appName(app_name)
        .master(os.environ.get("SPARK_MASTER", "local[2]"))
        .config("spark.sql.extensions", "io.delta.sql.DeltaSparkSessionExtension")
        .config("spark.sql.catalog.spark_catalog", "org.apache.spark.sql.delta.catalog.DeltaCatalog")
        .config("spark.sql.session.timeZone", "UTC")
        .config("spark.sql.shuffle.partitions", os.environ.get("SPARK_SHUFFLE_PARTITIONS", "4"))
        .config("spark.driver.memory", s.driver_memory)
        .config("spark.ui.enabled", os.environ.get("SPARK_UI", "false"))
        .config("spark.databricks.delta.retentionDurationCheck.enabled", "true")
        .config("spark.sql.adaptive.enabled", "true")
    )
    builder = builder.config("spark.jars", ",".join(jars)) if jars else builder.config("spark.jars.packages", ",".join(PACKAGES))
    spark = builder.getOrCreate()
    spark.sparkContext.setLogLevel(os.environ.get("SPARK_LOG_LEVEL", "WARN"))
    return spark
