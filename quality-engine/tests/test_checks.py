"""DataTrust custom checks on valid and invalid data."""
from datetime import datetime, timedelta, timezone

import pandas as pd
import pytest

from conftest import make_rule
from datatrust_quality.checks import format_duration, run_custom
from datatrust_quality.frames import PandasFrame, to_utc

NOW = datetime(2026, 12, 28, 6, 0, tzinfo=timezone.utc)


def ref(df):
    return lambda _table: PandasFrame(df)


RECONCILE = make_rule("reconcile_sum", {"column": "amount", "reference_table": "fin.sap_ledger_totals",
                                        "reference_column": "amount", "tolerance_pct": 0.1}, dimension="ACCURACY")


def test_reconcile_sum_within_tolerance():
    out = run_custom(RECONCILE, PandasFrame(pd.DataFrame({"amount": [600.0, 400.0]})),
                     ref(pd.DataFrame({"amount": [1000.5]})), NOW)
    assert out.success and out.text.startswith("Reconciled (0.05% difference")
    assert out.observed == 1000.0 and out.expected == 1000.5 and out.total_rows == 2


def test_reconcile_sum_scorecard_difference():
    """The seeded estate: spend is ledger x 0.9966 -> '0.34% difference' (design Screen 2)."""
    ledger = 15_183_421.53
    out = run_custom(RECONCILE, PandasFrame(pd.DataFrame({"amount": [ledger * 0.9966]})),
                     ref(pd.DataFrame({"amount": [ledger]})), NOW)
    assert not out.success
    assert out.text == "0.34% difference"
    assert out.failed_rows is None  # no row counts -> check score 0


def test_reconcile_sum_zero_reference():
    out = run_custom(RECONCILE, PandasFrame(pd.DataFrame({"amount": [5.0]})), ref(pd.DataFrame({"amount": []})), NOW)
    assert not out.success and out.text == "no reference total"
    ok = run_custom(RECONCILE, PandasFrame(pd.DataFrame({"amount": []})), ref(pd.DataFrame({"amount": []})), NOW)
    assert ok.success


def test_reconcile_sum_handles_decimal_strings():
    out = run_custom(RECONCILE, PandasFrame(pd.DataFrame({"amount": ["10.00", "x", None]})),
                     ref(pd.DataFrame({"amount": [10]})), NOW)
    assert out.success


FRESH = make_rule("freshness_within_hours", {"column": "loaded_at", "max_hours": 2}, dimension="TIMELINESS")


@pytest.mark.parametrize("value", [
    datetime(2026, 12, 28, 5, 15),                                  # naive UTC (SQL Server datetime2)
    pd.Timestamp("2026-12-28 05:15:00"),
    "2026-12-28T05:15:00Z",                                         # files
    datetime(2026, 12, 28, 16, 15, tzinfo=timezone(timedelta(hours=11))),   # aware, Sydney
])
def test_freshness_passes_for_recent_load(value):
    out = run_custom(FRESH, PandasFrame(pd.DataFrame({"loaded_at": [value]})), ref(pd.DataFrame()), NOW)
    assert out.success, out.text
    assert out.text == "Loaded 45 min ago"


def test_freshness_late_data_scorecard_text():
    df = pd.DataFrame({"loaded_at": [NOW - timedelta(hours=9), NOW - timedelta(hours=3, minutes=12)]})
    out = run_custom(FRESH, PandasFrame(df), ref(pd.DataFrame()), NOW)
    assert not out.success
    assert out.text == "3 h 12 min"
    assert out.observed == 3.2 and out.expected == 2.0


def test_freshness_no_rows_fails():
    out = run_custom(FRESH, PandasFrame(pd.DataFrame({"loaded_at": []})), ref(pd.DataFrame()), NOW)
    assert not out.success and out.text == "No data loaded"


ROWS = make_rule("row_count_matches_source", {"source_table": "fin.sap_invoice_line", "tolerance_pct": 0},
                 dimension="COMPLETENESS")


def test_row_count_matches_source():
    out = run_custom(ROWS, PandasFrame(pd.DataFrame({"a": [1, 2, 3]})), ref(pd.DataFrame({"a": [1, 2, 3]})), NOW)
    assert out.success and out.text == "3 rows match source" and out.failed_rows == 0


def test_row_count_mismatch_has_row_counts_for_scoring():
    out = run_custom(ROWS, PandasFrame(pd.DataFrame({"a": range(95)})), ref(pd.DataFrame({"a": range(100)})), NOW)
    assert not out.success
    assert (out.failed_rows, out.total_rows) == (5, 100)
    assert out.text == "95 rows vs 100 in source"


def test_row_count_tolerance():
    rule = make_rule("row_count_matches_source", {"source_table": "x.y", "tolerance_pct": 5})
    out = run_custom(rule, PandasFrame(pd.DataFrame({"a": range(96)})), ref(pd.DataFrame({"a": range(100)})), NOW)
    assert out.success


@pytest.mark.parametrize("minutes, text", [(0, "0 min"), (45, "45 min"), (60, "1 h"), (192, "3 h 12 min"),
                                           (47 * 60 + 5, "47 h 5 min"), (50 * 60, "2 days 2 h"), (72 * 60, "3 days")])
def test_format_duration(minutes, text):
    assert format_duration(timedelta(minutes=minutes)) == text


def test_to_utc():
    assert to_utc(None) is None
    assert to_utc(pd.NaT) is None
    assert to_utc(datetime(2026, 1, 1)).tzinfo == timezone.utc
    with pytest.raises(TypeError):
        to_utc(42)
