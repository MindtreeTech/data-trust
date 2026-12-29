"""DataTrust custom checks (CONTRACT section 7): reconcile_sum, freshness_within_hours, row_count_matches_source.

They work on the Frame adapter (frames.py), so the same code runs on pandas (local) and Spark (Databricks).
"""
from __future__ import annotations

import math
from datetime import datetime, timedelta
from typing import Callable

from .frames import Frame, to_utc
from .results import Outcome
from .rules import Rule

ReferenceLoader = Callable[[str], Frame]


def format_duration(delta: timedelta) -> str:
    """3 h 12 min / 45 min / 2 days 3 h (the scorecard 'Result' column)."""
    minutes = max(0, int(delta.total_seconds() // 60))
    if minutes < 60:
        return f"{minutes} min"
    hours, mins = divmod(minutes, 60)
    if hours < 48:
        return f"{hours} h {mins} min" if mins else f"{hours} h"
    days, hours = divmod(hours, 24)
    return f"{days} days {hours} h" if hours else f"{days} days"


def reconcile_sum(rule: Rule, frame: Frame, reference: ReferenceLoader, now: datetime) -> Outcome:
    kw = rule.kwargs
    tol = float(kw["tolerance_pct"])
    observed = frame.sum(kw["column"]) or 0.0
    ref_frame = reference(kw["reference_table"])
    expected = ref_frame.sum(kw["reference_column"]) or 0.0
    if expected == 0:
        diff_pct = 0.0 if observed == 0 else math.inf
    else:
        diff_pct = abs(observed - expected) / abs(expected) * 100.0
    ok = diff_pct <= tol
    pct_text = "no reference total" if math.isinf(diff_pct) else f"{diff_pct:.2f}% difference"
    return Outcome(
        success=ok, observed=round(observed, 2), expected=round(expected, 2), total_rows=frame.count(),
        text=pct_text if not ok else f"Reconciled ({pct_text}, tolerance {tol:g}%)",
    )


def freshness_within_hours(rule: Rule, frame: Frame, reference: ReferenceLoader, now: datetime) -> Outcome:
    kw = rule.kwargs
    max_hours = float(kw["max_hours"])
    latest = to_utc(frame.max(kw["column"]))
    if latest is None:
        return Outcome(success=False, expected=f"{max_hours:g} h", total_rows=frame.count(), text="No data loaded")
    age = to_utc(now) - latest
    age_hours = age.total_seconds() / 3600.0
    ok = age_hours <= max_hours
    return Outcome(
        success=ok, observed=round(age_hours, 2), expected=max_hours, total_rows=frame.count(),
        text=format_duration(age) if not ok else f"Loaded {format_duration(age)} ago",
    )


def row_count_matches_source(rule: Rule, frame: Frame, reference: ReferenceLoader, now: datetime) -> Outcome:
    kw = rule.kwargs
    tol = float(kw.get("tolerance_pct", 0))
    observed = frame.count()
    expected = reference(kw["source_table"]).count()
    diff = abs(observed - expected)
    ok = diff <= expected * tol / 100.0
    total = max(observed, expected)
    return Outcome(
        success=ok, observed=observed, expected=expected, failed_rows=diff, total_rows=total,
        text=f"{observed:,} rows match source" if ok else f"{observed:,} rows vs {expected:,} in source",
    )


CUSTOM = {
    "reconcile_sum": reconcile_sum,
    "freshness_within_hours": freshness_within_hours,
    "row_count_matches_source": row_count_matches_source,
}


def run_custom(rule: Rule, frame: Frame, reference: ReferenceLoader, now: datetime) -> Outcome:
    return CUSTOM[rule.expectation](rule, frame, reference, now)
