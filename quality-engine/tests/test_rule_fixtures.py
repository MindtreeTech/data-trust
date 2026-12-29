"""Design section 12 'Quality rule' tests: each rule against its valid and invalid data (from the YAML)."""
from datetime import datetime, timezone

import pytest

from conftest import RULES_DIR
from datatrust_quality.fixtures import fixture_frame, resolve_value, run_fixture
from datatrust_quality.rules import load_rules

NOW = datetime(2026, 12, 28, 6, 0, tzinfo=timezone.utc)
CASES = [(ds, r) for ds in load_rules(RULES_DIR) for r in ds.rules]


@pytest.mark.parametrize("ds, rule", CASES, ids=[r.key for _, r in CASES])
def test_rule_passes_on_valid_data(ds, rule, gx_runner):
    res = run_fixture(rule, ds, "valid", gx_runner, NOW)
    assert res.status == "PASSED", res.result_text
    assert res.score == 100.0


@pytest.mark.parametrize("ds, rule", CASES, ids=[r.key for _, r in CASES])
def test_rule_fails_on_invalid_data(ds, rule, gx_runner):
    res = run_fixture(rule, ds, "invalid", gx_runner, NOW)
    assert res.status == "FAILED", res.result_text
    assert res.result_text
    assert len(res.masked_sample) <= 20


def test_relative_times():
    assert resolve_value("now-3h12m", NOW) == datetime(2026, 12, 28, 2, 48)
    assert resolve_value("now-2d", NOW) == datetime(2026, 12, 26, 6, 0)
    assert resolve_value("now", NOW) == datetime(2026, 12, 28, 6, 0)
    assert resolve_value("nowhere", NOW) == "nowhere"
    assert len(fixture_frame([{"a": 1}], NOW, repeat=3)) == 3
