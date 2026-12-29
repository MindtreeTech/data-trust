"""'Quality rule' tests (design section 12): every rule carries valid and invalid test data in its YAML `tests` block.

Rows may use relative timestamps such as `now-3h12m`, `now-45m` or `now-2d` so freshness rules are testable.
Used by pytest (tests/test_rule_fixtures.py) and by `dt-quality test-rules` in CI.
"""
from __future__ import annotations

import re
from datetime import datetime, timedelta
from typing import Any

import pandas as pd

from .engine import evaluate_rule
from .results import CheckResult
from .rules import DatasetRules, Rule

REL_TIME = re.compile(r"^now(?:-(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m)?)?$")


def resolve_value(value: Any, now: datetime) -> Any:
    if isinstance(value, str):
        m = REL_TIME.match(value)
        if m and (value == "now" or any(m.groups())):
            d, h, mins = (int(g) if g else 0 for g in m.groups())
            return (now - timedelta(days=d, hours=h, minutes=mins)).replace(tzinfo=None)  # naive UTC, like SQL Server
    return value


def fixture_frame(rows: list[dict], now: datetime, repeat: int = 1) -> pd.DataFrame:
    resolved = [{k: resolve_value(v, now) for k, v in row.items()} for row in rows] * repeat
    return pd.DataFrame(resolved)


def run_fixture(rule: Rule, ds: DatasetRules, case: str, gx_runner: Any, now: datetime) -> CheckResult:
    if not rule.tests or case not in rule.tests:
        raise KeyError(f"rule {rule.key} has no '{case}' test data")
    fx = rule.tests[case]
    df = fixture_frame(fx["rows"], now, int(fx.get("repeat", 1)))
    ref_df = fixture_frame(fx.get("reference", []), now)
    return evaluate_rule(rule, ds, df, lambda _table: ref_df, gx_runner, now, clock=lambda: now)


def check_all(datasets: list[DatasetRules], gx_runner: Any, now: datetime) -> list[str]:
    """Return a list of problems: rules without tests, valid data not PASSED, invalid data not FAILED."""
    problems: list[str] = []
    for ds in datasets:
        for rule in ds.rules:
            if not rule.tests:
                problems.append(f"{rule.key}: no tests (valid/invalid) defined")
                continue
            for case, want in (("valid", "PASSED"), ("invalid", "FAILED")):
                res = run_fixture(rule, ds, case, gx_runner, now)
                if res.status != want:
                    problems.append(f"{rule.key}: {case} data gave {res.status} ({res.result_text}), expected {want}")
    return problems
