"""Read monitored data into dataframes, and a small adapter the custom checks use (pandas or Spark).

Local mode: SQL tables of DataTrustEstate via SQLAlchemy + pymssql (read-only dt_scanner login) and files under
ESTATE_FILES via pandas. Databricks mode: Unity Catalog tables and files via Spark.
"""
from __future__ import annotations

import math
import os
import re
from datetime import date, datetime, timezone
from decimal import Decimal
from typing import Any, Protocol

import pandas as pd

TABLE_RE = re.compile(r"^[a-z][a-z0-9_]*\.[a-z][a-z0-9_]*$")


class Frame(Protocol):
    """What the DataTrust custom checks need from a dataframe."""

    native: Any

    def count(self) -> int: ...
    def sum(self, column: str) -> float | None: ...
    def max(self, column: str) -> Any: ...
    def rows(self, limit: int) -> list[dict]: ...


class PandasFrame:
    def __init__(self, df: pd.DataFrame):
        self.native = df

    def count(self) -> int:
        return int(len(self.native))

    def sum(self, column: str) -> float | None:
        col = pd.to_numeric(self.native[column], errors="coerce")
        return None if col.notna().sum() == 0 else float(col.sum())

    def max(self, column: str) -> Any:
        col = self.native[column].dropna()
        if col.empty:
            return None
        if not pd.api.types.is_datetime64_any_dtype(col):
            converted = pd.to_datetime(col, errors="coerce", utc=True)
            if converted.notna().all():
                col = converted
        return col.max()

    def rows(self, limit: int) -> list[dict]:
        return self.native.head(limit).to_dict(orient="records")


class SparkFrame:  # pragma: no cover - exercised on Databricks only
    def __init__(self, df: Any):
        self.native = df

    def count(self) -> int:
        return int(self.native.count())

    def sum(self, column: str) -> float | None:
        from pyspark.sql import functions as F  # noqa: PLC0415
        value = self.native.agg(F.sum(F.col(column).cast("double"))).first()[0]
        return None if value is None else float(value)

    def max(self, column: str) -> Any:
        from pyspark.sql import functions as F  # noqa: PLC0415
        return self.native.agg(F.max(column)).first()[0]

    def rows(self, limit: int) -> list[dict]:
        return [r.asDict() for r in self.native.limit(limit).collect()]


def wrap(df: Any) -> Frame:
    return PandasFrame(df) if isinstance(df, pd.DataFrame) else SparkFrame(df)


def normalise_pandas(df: pd.DataFrame) -> pd.DataFrame:
    """pymssql returns DECIMAL as Decimal objects; make them floats so GX range checks and sums behave."""
    for col in df.columns:
        if df[col].dtype == object:
            non_null = df[col].dropna()
            if not non_null.empty and all(isinstance(v, Decimal) for v in non_null.head(50)):
                df[col] = df[col].map(lambda v: None if v is None else float(v)).astype("float64")
    return df


def check_table_name(table: str) -> tuple[str, str]:
    if not TABLE_RE.match(table):
        raise ValueError(f"invalid table name {table!r} (expected schema.table)")
    schema, name = table.split(".")
    return schema, name


class PandasLoader:
    """Loads rule sources for local mode. `engine` is any SQLAlchemy engine (SQL Server locally, sqlite in tests)."""

    def __init__(self, engine: Any, files_root: str):
        self.engine = engine
        self.files_root = files_root

    def table(self, table: str) -> pd.DataFrame:
        import sqlalchemy as sa  # noqa: PLC0415
        schema, name = check_table_name(table)
        stmt = sa.select(sa.text("*")).select_from(sa.table(name, schema=schema))
        with self.engine.connect() as conn:
            return normalise_pandas(pd.read_sql(stmt, conn))

    def file(self, path: str, fmt: str | None = None) -> pd.DataFrame:
        full = safe_join(self.files_root, path)
        fmt = fmt or full.rsplit(".", 1)[-1]
        if fmt == "csv":
            # Bronze files are raw: read every column as text, empty cells as missing.
            return pd.read_csv(full, dtype=str, keep_default_na=False, na_values=[""])
        if fmt == "parquet":
            return pd.read_parquet(full)
        raise ValueError(f"unsupported file format {fmt}")

    def source(self, source: dict) -> pd.DataFrame:
        if source["type"] == "sql":
            return self.table(source["table"])
        return self.file(source["path"], source.get("format"))

    def reference(self, table: str) -> pd.DataFrame:
        return self.table(table)


class SparkLoader:  # pragma: no cover - exercised on Databricks only
    def __init__(self, spark: Any, catalog: str, files_root: str):
        self.spark = spark
        self.catalog = catalog
        self.files_root = files_root.rstrip("/")

    def _uc(self, table: str) -> str:
        check_table_name(table)
        return f"{self.catalog}.{table}"

    def source(self, source: dict) -> Any:
        if source["type"] == "sql":
            return self.spark.read.table(source.get("uc_table") or self._uc(source["table"]))
        fmt = source.get("format") or source["path"].rsplit(".", 1)[-1]
        reader = self.spark.read.format(fmt)
        if fmt == "csv":
            reader = reader.option("header", "true").option("inferSchema", "false")
        return reader.load(f"{self.files_root}/{source['path']}")

    def reference(self, table: str) -> Any:
        return self.spark.read.table(self._uc(table))


def safe_join(root: str, rel: str) -> str:
    if ".." in rel.replace("\\", "/").split("/") or os.path.isabs(rel):
        raise ValueError(f"file path must be relative and inside the estate: {rel}")
    return os.path.join(root, *rel.split("/"))


def mssql_engine(host: str, port: int, database: str, user: str, password: str):
    import sqlalchemy as sa  # noqa: PLC0415
    url = sa.engine.URL.create("mssql+pymssql", username=user, password=password, host=host, port=port,
                               database=database)
    return sa.create_engine(url, pool_pre_ping=True, connect_args={"login_timeout": 15, "timeout": 120})


def to_utc(value: Any) -> datetime | None:
    """Timestamps from SQL Server are naive UTC; files carry ISO strings. Return an aware UTC datetime."""
    if value is None or value is pd.NaT or (isinstance(value, float) and math.isnan(value)):
        return None
    if isinstance(value, pd.Timestamp):
        if pd.isna(value):
            return None
        value = value.to_pydatetime()
    elif isinstance(value, str):
        value = pd.Timestamp(value).to_pydatetime()
    elif isinstance(value, date) and not isinstance(value, datetime):
        value = datetime(value.year, value.month, value.day)
    if not isinstance(value, datetime):
        raise TypeError(f"not a timestamp: {value!r}")
    return value.replace(tzinfo=timezone.utc) if value.tzinfo is None else value.astimezone(timezone.utc)
