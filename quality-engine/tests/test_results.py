"""Payload shape vs CONTRACT section 6 (POST /check-runs) and the Bronze line (section 7)."""
from datetime import datetime, timezone

import pytest

from conftest import make_rule
from datatrust_quality.results import (API_RESULT_KEYS, CheckResult, Outcome, check_runs_payload, check_score,
                                       error_result, from_outcome, iso, local_block_list)

T0 = datetime(2026, 12, 28, 6, 0, tzinfo=timezone.utc)
T1 = datetime(2026, 12, 28, 6, 0, 1, 250000, tzinfo=timezone.utc)


@pytest.mark.parametrize("status, failed, total, score", [
    ("PASSED", None, None, 100.0), ("PASSED", 3, 10, 100.0), ("FAILED", 25, 100, 75.0), ("FAILED", 200, 100, 0.0),
    ("FAILED", None, None, 0.0), ("FAILED", 1, 0, 0.0), ("ERROR", 0, 10, 0.0)])
def test_check_score(status, failed, total, score):
    assert check_score(status, failed, total) == score


def test_payload_shape():
    rule = make_rule("expect_column_values_to_be_unique", {"column": "tax_id"}, severity="CRITICAL",
                     blocks_publication=True, dataset="gold.dim_vendor")
    res = from_outcome(rule, Outcome(False, observed=28, expected=0, failed_rows=28, total_rows=1200,
                                     text="14 duplicates", sample=[{"tax_id": "1"}]), T0, T1)
    res.rule_version = 3
    payload = check_runs_payload("run-1", [res])
    assert set(payload) == {"runId", "results"}
    (item,) = payload["results"]
    assert tuple(item) == API_RESULT_KEYS
    assert item == {"ruleKey": "fin.test.rule", "ruleVersion": 3, "dataset": "gold.dim_vendor",
                    "startedAt": "2026-12-28T06:00:00.000Z", "finishedAt": "2026-12-28T06:00:01.250Z",
                    "status": "FAILED", "observedValue": "28", "expectedValue": "0", "failedRowCount": 28,
                    "totalRowCount": 1200, "resultText": "14 duplicates", "maskedSample": [{"tax_id": "1"}]}
    assert local_block_list([res]) == ["gold.dim_vendor"]


def test_passed_results_carry_no_sample():
    rule = make_rule("expect_column_values_to_not_be_null", {"column": "a"})
    res = from_outcome(rule, Outcome(True, sample=[{"a": 1}]), T0, T1)
    assert res.to_api()["maskedSample"] == []


def test_error_result_and_bronze_line():
    rule = make_rule("reconcile_sum", {}, dimension="ACCURACY", severity="CRITICAL", blocks_publication=True)
    res = error_result(rule, ValueError("boom"), T0, T1)
    assert res.status == "ERROR" and res.score == 0.0 and "ValueError: boom" in res.result_text
    line = res.to_bronze("run-9", "local", "abc", posted=True)
    assert line["runId"] == "run-9" and line["dimension"] == "ACCURACY" and line["severity"] == "CRITICAL"
    assert line["blocksPublication"] is True and line["checkScore"] == 0.0 and line["posted"] is True
    assert set(API_RESULT_KEYS) <= set(line)
    assert local_block_list([res]) == []  # errors do not block (they are not failures of the data)


def test_float_values_are_readable_text():
    rule = make_rule("reconcile_sum", {})
    res = from_outcome(rule, Outcome(False, observed=15132260.9, expected=15183421.53), T0, T1)
    assert (res.observed_value, res.expected_value) == ("15132260.9", "15183421.53")


def test_bad_status_rejected():
    with pytest.raises(ValueError):
        CheckResult(rule=make_rule("x", {}), status="WARN", started_at=T0, finished_at=T1)


def test_iso_naive_is_utc():
    assert iso(datetime(2026, 1, 1)) == "2026-01-01T00:00:00.000Z"
