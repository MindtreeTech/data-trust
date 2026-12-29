"""Rules map to Great Expectations 1.x expectations; GX results map to DataTrust outcomes."""
import json
from pathlib import Path

import pandas as pd
import pytest

from conftest import RULES_DIR, make_rule
from datatrust_quality.gx_runner import build_expectation, expectation_class, to_outcome
from datatrust_quality.rules import CUSTOM_CHECKS

SCHEMA = json.loads(Path(RULES_DIR / "schema.json").read_text(encoding="utf-8"))
ALLOWED = SCHEMA["$defs"]["rule"]["properties"]["expectation"]["enum"]
GX_NAMES = [n for n in ALLOWED if n not in CUSTOM_CHECKS]


def test_schema_lists_the_custom_checks():
    assert set(CUSTOM_CHECKS) <= set(ALLOWED)


@pytest.mark.parametrize("name", GX_NAMES)
def test_every_allowed_expectation_maps_to_a_gx_class(name):
    cls = expectation_class(name)
    assert cls.__name__.lower() == name.replace("_", "")


def test_unknown_expectation():
    with pytest.raises(ValueError):
        expectation_class("expect_the_impossible")


def test_every_repository_rule_builds(datasets):
    for ds in datasets:
        for rule in ds.rules:
            if not rule.is_custom:
                build_expectation(rule)  # kwargs accepted by the GX class


def test_duplicates_counted_as_distinct_values(gx_runner):
    """14 tax IDs used twice -> 28 unexpected rows but '14 duplicates' (design Screen 2)."""
    ids = [f"T{i}" for i in range(100)] + [f"T{i}" for i in range(14)]
    df = pd.DataFrame({"vendor_id": [f"V{i}" for i in range(len(ids))], "tax_id": ids})
    out = gx_runner.validate(make_rule("expect_column_values_to_be_unique", {"column": "tax_id"}), df)
    assert not out.success
    assert out.text == "14 duplicates"
    assert (out.failed_rows, out.total_rows) == (28, 114)
    assert len(out.sample) == 20 and {"vendor_id", "tax_id"} <= set(out.sample[0])


def test_invalid_currency_rows(gx_runner):
    codes = ["AUD"] * 2978 + ["XXX", "AU$", "usd", "A"] * 5 + ["XXX", "AU$"]
    df = pd.DataFrame({"po_line_id": range(len(codes)), "currency_code": codes})
    rule = make_rule("expect_column_values_to_be_in_set",
                     {"column": "currency_code", "value_set": ["AUD", "USD", "NZD", "EUR", "GBP", "SGD"]})
    out = gx_runner.validate(rule, df)
    assert out.text == "22 rows" and out.failed_rows == 22 and out.total_rows == 3000
    assert all(r["currency_code"] != "AUD" for r in out.sample)


def test_missing_values_text(gx_runner):
    df = pd.DataFrame({"name": ["a", None, None, "b"]})
    out = gx_runner.validate(make_rule("expect_column_values_to_not_be_null", {"column": "name"}), df)
    assert out.text == "2 missing" and out.failed_rows == 2 and out.total_rows == 4


def test_row_count_outcome(gx_runner):
    rule = make_rule("expect_table_row_count_to_be_between", {"min_value": 5, "max_value": 10})
    out = gx_runner.validate(rule, pd.DataFrame({"a": [1, 2]}))
    assert not out.success and out.text == "2 rows (expected 5..10)" and out.failed_rows is None


def test_missing_column_raises(gx_runner):
    with pytest.raises(Exception):
        gx_runner.validate(make_rule("expect_column_values_to_not_be_null", {"column": "nope"}),
                           pd.DataFrame({"a": [1]}))


def test_to_outcome_spark_style_partial_list():
    rule = make_rule("expect_column_values_to_be_in_set", {"column": "c", "value_set": ["A"]})
    out = to_outcome(rule, False, {"unexpected_count": 3, "element_count": 10,
                                   "partial_unexpected_list": ["B", "C", "D"]}, df=object())
    assert out.sample == [{"c": "B"}, {"c": "C"}, {"c": "D"}]
    assert out.text == "3 rows"
