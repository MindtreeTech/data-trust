"""Run rules that map to Great Expectations 1.x expectations, on an ephemeral GX context.

pandas dataframes locally, Spark dataframes on Databricks (ENGINE_MODE=databricks). Each rule is validated on its own
so every rule produces one check result.
"""
from __future__ import annotations

import logging
import os
from typing import Any

os.environ.setdefault("GX_ANALYTICS_ENABLED", "False")
logging.getLogger("great_expectations").setLevel(logging.WARNING)

import great_expectations as gx  # noqa: E402
import pandas as pd  # noqa: E402

from .results import Outcome  # noqa: E402
from .rules import Rule  # noqa: E402

log = logging.getLogger(__name__)

DUPLICATE_EXPECTATIONS = {"expect_column_values_to_be_unique", "expect_compound_columns_to_be_unique"}
MISSING_EXPECTATIONS = {"expect_column_values_to_not_be_null"}


def expectation_class(name: str) -> type:
    """expect_column_values_to_not_be_null -> gx.expectations.ExpectColumnValuesToNotBeNull."""
    cls_name = "".join(part[:1].upper() + part[1:] for part in name.split("_"))
    try:
        return getattr(gx.expectations, cls_name)
    except AttributeError as exc:
        raise ValueError(f"unknown Great Expectations expectation {name} ({cls_name})") from exc


def build_expectation(rule: Rule):
    return expectation_class(rule.expectation)(**rule.kwargs)


class GxRunner:
    def __init__(self, mode: str = "pandas"):
        self.mode = mode
        self.context = gx.get_context(mode="ephemeral")
        try:  # no tqdm progress bars in container logs
            from great_expectations.data_context.types.base import ProgressBarsConfig  # noqa: PLC0415
            self.context.variables.progress_bars = ProgressBarsConfig(globally=False)
        except Exception:  # noqa: BLE001 - cosmetic only
            pass
        if mode == "spark":  # pragma: no cover - Databricks
            source = self.context.data_sources.add_spark("datatrust")
        else:
            source = self.context.data_sources.add_pandas("datatrust")
        self._batch_definition = source.add_dataframe_asset("frame").add_batch_definition_whole_dataframe("whole")

    def validate(self, rule: Rule, df: Any, sample_rows: int = 20) -> Outcome:
        batch = self._batch_definition.get_batch(batch_parameters={"dataframe": df})
        result_format: dict[str, Any] = (
            {"result_format": "COMPLETE"} if isinstance(df, pd.DataFrame)
            else {"result_format": "SUMMARY", "partial_unexpected_count": sample_rows}
        )
        res = batch.validate(build_expectation(rule), result_format=result_format)
        _raise_on_exception(rule, res)
        return to_outcome(rule, bool(res.success), dict(res.result or {}), df, sample_rows)


def _raise_on_exception(rule: Rule, res: Any) -> None:
    info = getattr(res, "exception_info", None) or {}
    candidates = [info] if "raised_exception" in info else [v for v in info.values() if isinstance(v, dict)]
    for item in candidates:
        if item.get("raised_exception"):
            raise RuntimeError(f"{rule.expectation} failed to run: {item.get('exception_message')}")


def to_outcome(rule: Rule, success: bool, result: dict, df: Any, sample_rows: int = 20) -> Outcome:
    """Map a GX validation result to a DataTrust outcome (counts, result text, sample)."""
    name = rule.expectation
    if name == "expect_table_row_count_to_be_between":
        observed = int(result.get("observed_value") or 0)
        lo, hi = rule.kwargs.get("min_value"), rule.kwargs.get("max_value")
        expected = f"{'' if lo is None else lo}..{'' if hi is None else hi}"
        text = f"{observed:,} rows" if success else f"{observed:,} rows (expected {expected})"
        return Outcome(success=success, observed=observed, expected=expected, total_rows=observed, text=text)

    unexpected = int(result.get("unexpected_count") or 0)
    total = result.get("element_count")
    total = int(total) if total is not None else None
    if name in DUPLICATE_EXPECTATIONS:
        values = result.get("unexpected_list")
        if values is None:
            values = result.get("partial_unexpected_list") or []
        distinct = len({_hashable(v) for v in values}) if values else unexpected
        text = "No duplicates" if success else f"{distinct:,} duplicates"
    elif name in MISSING_EXPECTATIONS:
        text = "All filled" if success else f"{unexpected:,} missing"
    else:
        text = "All valid" if success else f"{unexpected:,} rows"
    sample = [] if success else _sample(rule, result, df, sample_rows)
    return Outcome(success=success, observed=unexpected, expected=0, failed_rows=unexpected, total_rows=total,
                   text=text, sample=sample)


def _hashable(v: Any) -> Any:
    if isinstance(v, dict):
        return tuple(sorted((k, _hashable(x)) for k, x in v.items()))
    if isinstance(v, list):
        return tuple(_hashable(x) for x in v)
    return v


def _sample(rule: Rule, result: dict, df: Any, n: int) -> list[dict]:
    idx = result.get("unexpected_index_list")
    if isinstance(df, pd.DataFrame) and idx:
        labels = [i for i in idx[:n] if not isinstance(i, dict)]
        if labels:
            return df.loc[labels].to_dict(orient="records")
        return [dict(i) for i in idx[:n]]
    partial = result.get("partial_unexpected_list") or []
    column = rule.kwargs.get("column", "value")
    return [v if isinstance(v, dict) else {column: v} for v in partial[:n]]
