"""Local SparkSession for the transform tests. Transforms use only built-in Spark functions and DataFrames are built
with SQL VALUES (datatrust_lakehouse.sparkutil), so no Python worker and no Hadoop winutils are needed: the tests run on
Windows dev machines as well as Linux CI. Delta IO (tables.py) is exercised in the container, not here."""
import os
import sys

import pytest

pyspark = pytest.importorskip("pyspark", reason="pyspark not installed (pip install -e .[dev])")


@pytest.fixture(scope="session")
def spark():
    os.environ.setdefault("PYSPARK_PYTHON", sys.executable)
    from pyspark.sql import SparkSession
    try:
        s = (SparkSession.builder.master("local[1]").appName("dt-lakehouse-tests")
             .config("spark.sql.session.timeZone", "UTC").config("spark.sql.shuffle.partitions", "1")
             .config("spark.ui.enabled", "false").config("spark.sql.ansi.enabled", "true").getOrCreate())
    except Exception as exc:  # noqa: BLE001 - no Java
        pytest.skip(f"Spark unavailable: {exc}")
    s.sparkContext.setLogLevel("ERROR")
    yield s
    s.stop()
