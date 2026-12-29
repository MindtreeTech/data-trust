"""Small helpers that build DataFrames without Python workers (SQL VALUES), so they run anywhere -
including Windows dev machines where PySpark's Python workers are often blocked."""
from __future__ import annotations

from datetime import date, datetime
from typing import Any, Iterable, Sequence


def sql_literal(v: Any) -> str:
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return repr(v)
    if isinstance(v, datetime):
        return f"TIMESTAMP'{v:%Y-%m-%d %H:%M:%S.%f}'"
    if isinstance(v, date):
        return f"DATE'{v:%Y-%m-%d}'"
    return "'" + str(v).replace("\\", "\\\\").replace("'", "\\'") + "'"


def values_df(spark, columns: Sequence[tuple[str, str]], rows: Iterable[Sequence[Any]]):
    """columns = [(name, spark_sql_type)], rows = tuples. Types are enforced with CAST."""
    rows = list(rows)
    names = [c for c, _ in columns]
    raw = [f"c{i}" for i in range(len(columns))]
    select = ", ".join(f"CAST({r} AS {t}) AS `{n}`" for r, (n, t) in zip(raw, columns))
    if not rows:
        nulls = ", ".join("NULL" for _ in columns)
        return spark.sql(f"SELECT {select} FROM VALUES ({nulls}) AS t({', '.join(raw)}) WHERE false")
    vals = ", ".join("(" + ", ".join(sql_literal(v) for v in row) + ")" for row in rows)
    df = spark.sql(f"SELECT {select} FROM VALUES {vals} AS t({', '.join(raw)})")
    assert df.columns == names
    return df


def ts_lit(value: datetime):
    """A UTC timestamp literal. F.lit(datetime) converts naive datetimes with the *machine's* local time zone
    (time.mktime) and fails for 9999-12-31; a SQL literal is read in the session time zone (UTC)."""
    from pyspark.sql import functions as F  # noqa: PLC0415
    if value.tzinfo is not None:
        from datetime import timezone  # noqa: PLC0415
        value = value.astimezone(timezone.utc).replace(tzinfo=None)
    return F.expr(f"TIMESTAMP'{value:%Y-%m-%d %H:%M:%S.%f}'")
