from datetime import date, datetime

from helpers import datasets_df

from datatrust_lakehouse.platform_checks import COLUMNS, all_checks, consistency, coverage, freshness
from datatrust_lakehouse.sparkutil import values_df

NOW = datetime(2026, 12, 28, 6, 0)
RULE_COLS = [("dataset_id", "string"), ("severity", "string"), ("active", "boolean")]


def test_coverage(spark):
    ds = datasets_df(spark, [("d1", "gold.a", "CERTIFIED"), ("d2", "gold.b", "CERTIFIED"), ("d3", "gold.c", "IN_REVIEW")])
    ok_rules = values_df(spark, RULE_COLS, [("d1", "CRITICAL", True), ("d2", "CRITICAL", True)])
    (r,) = coverage(spark, ds, ok_rules, NOW).collect()
    assert r.status == "PASSED" and r.observed == "0"
    bad_rules = values_df(spark, RULE_COLS, [("d1", "CRITICAL", True), ("d2", "CRITICAL", False), ("d2", "LOW", True)])
    (r,) = coverage(spark, ds, bad_rules, NOW).collect()
    assert r.status == "FAILED" and r.observed == "1" and "gold.b" in r.detail and r.on_failure == "Suspend certification"


def test_freshness(spark):
    s = values_df(spark, [("finished_at", "timestamp")], [(datetime(2026, 12, 28, 4, 0),)])
    assert freshness(spark, s, NOW, 3).first().status == "PASSED"
    (r,) = freshness(spark, s, NOW, 1).collect()
    assert r.status == "FAILED" and r.observed == "2.0" and r.on_failure == "Alert the data engineer"
    assert freshness(spark, None, NOW, 3).first().status == "FAILED"


SCORE = [("dataset_id", "string"), ("score_date", "date"), ("overall", "double"), ("dataset_qualified_name", "string")]


def test_consistency(spark):
    gold = values_df(spark, SCORE, [("d1", date(2026, 12, 27), 93.2, "gold.a"), ("d2", date(2026, 12, 27), 80.0, "gold.b"),
                                    ("d3", date(2026, 12, 27), 70.0, "gold.c")])
    portal = values_df(spark, SCORE[:3], [("d1", date(2026, 12, 27), 93.6), ("d2", date(2026, 12, 27), 81.0)])
    (r,) = consistency(spark, gold, portal, NOW, 0.5).collect()
    assert r.status == "FAILED" and r.observed == "1" and "gold.b@2026-12-27" in r.detail and "1 of 2" in r.detail
    (ok,) = consistency(spark, gold.where("dataset_id = 'd1'"), portal, NOW, 0.5).collect()
    assert ok.status == "PASSED"


def test_all_checks_shape(spark):
    s = values_df(spark, [("finished_at", "timestamp")], [(NOW,)])
    df = all_checks(spark, None, None, s, None, None, NOW, 3, 0.5)
    assert df.columns == COLUMNS
    assert sorted(r.check_name for r in df.collect()) == ["coverage", "freshness"]
