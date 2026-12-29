from datetime import date, datetime

import pytest
from helpers import bronze_df, datasets_df, line

from datatrust_lakehouse.config import WEIGHTS
from datatrust_lakehouse.gold import (dim_date, dim_rule, fact_check_run, fact_data_issue,
                                      fact_dataset_score, scd2_dim_dataset)
from datatrust_lakehouse.silver import standardise_check_results
from datatrust_lakehouse.sparkutil import values_df

DS = [("uuid-1", "gold.fact_vendor_spend", "CERTIFIED"), ("uuid-2", "gold.dim_vendor", "CERTIFIED")]


def silver(spark, lines):
    return standardise_check_results(bronze_df(spark, lines), datasets_df(spark, DS))


def scorecard_lines():
    """gold.fact_vendor_spend on one day: two runs; the later run's result counts per rule."""
    early, late = "2026-12-28T01:00:00.000Z", "2026-12-28T05:00:00.000Z"
    return [
        line(run="r1", key="c1", dim="COMPLETENESS", status="FAILED", failed=50, total=100, finished=early),
        line(run="r2", key="c1", dim="COMPLETENESS", status="PASSED", finished=late),                 # 100
        line(run="r2", key="c2", dim="COMPLETENESS", status="FAILED", failed=10, total=100, finished=late),  # 90
        line(run="r2", key="a1", dim="ACCURACY", status="FAILED", finished=late),                     # 0 (no counts)
        line(run="r2", key="u1", dim="UNIQUENESS", status="FAILED", failed=28, total=1200, finished=late),
        line(run="r2", key="t1", dim="TIMELINESS", status="ERROR", finished=late),                    # 0
        line(run="r2", key="v1", dim="VALIDITY", status="PASSED", finished=late,
             dataset="gold.dim_vendor"),
        line(run="r3", key="c1", dim="COMPLETENESS", status="FAILED", failed=1, total=2,
             finished="2026-12-29T00:30:00.000Z"),
    ]


def test_fact_dataset_score_follows_contract_scoring(spark):
    out = {(r.dataset_qualified_name, r.score_date): r for r in fact_dataset_score(silver(spark, scorecard_lines())).collect()}
    r = out[("gold.fact_vendor_spend", date(2026, 12, 28))]
    uniq = 100 * (1 - 28 / 1200)
    assert r.completeness == pytest.approx(95.0)       # mean(100, 90): latest run of c1 only
    assert r.accuracy == 0.0 and r.timeliness == 0.0 and r.uniqueness == pytest.approx(uniq)
    assert r.validity is None                           # no validity checks for this dataset
    expected = (25 * 95 + 30 * 0 + 20 * 0 + 15 * uniq) / (25 + 30 + 20 + 15)
    assert r.overall == pytest.approx(expected)
    assert (r.checks_run, r.checks_passed) == (6, 1)    # every run that day
    assert r.dataset_id == "uuid-1" and r.date_key == 20261228
    v = out[("gold.dim_vendor", date(2026, 12, 28))]
    assert v.overall == 100.0 and v.validity == 100.0
    nxt = out[("gold.fact_vendor_spend", date(2026, 12, 29))]
    assert nxt.overall == 50.0 and nxt.completeness == 50.0


def test_fact_dataset_score_only_active_rules(spark):
    active = values_df(spark, [("rule_key", "string")], [("c1",), ("u1",)])
    r = next(x for x in fact_dataset_score(silver(spark, scorecard_lines()), active).collect()
             if x.dataset_qualified_name == "gold.fact_vendor_spend" and x.score_date == date(2026, 12, 28))
    uniq = 100 * (1 - 28 / 1200)
    assert r.completeness == 100.0 and r.accuracy is None
    assert r.overall == pytest.approx((25 * 100 + 15 * uniq) / 40)


def test_reconciliation_scores_match_raw_results(spark):
    """Design section 12 'Reconciliation: scores match raw results' - recompute in plain Python from the raw lines."""
    import json
    raw = [json.loads(x) for x in scorecard_lines()]
    latest = {}
    for x in sorted(raw, key=lambda x: x["finishedAt"]):
        latest[(x["dataset"], x["finishedAt"][:10], x["ruleKey"])] = x

    def score(x):
        if x["status"] == "PASSED":
            return 100.0
        if x["status"] == "FAILED" and x["failedRowCount"] is not None and x["totalRowCount"]:
            return max(0.0, 100 * (1 - x["failedRowCount"] / x["totalRowCount"]))
        return 0.0
    expected = {}
    for (ds, day, _), x in latest.items():
        expected.setdefault((ds, day), {}).setdefault(x["dimension"], []).append(score(x))
    gold = {(r.dataset_qualified_name, r.score_date.isoformat()): r.overall
            for r in fact_dataset_score(silver(spark, scorecard_lines())).collect()}
    for key, dims in expected.items():
        means = {d: sum(v) / len(v) for d, v in dims.items()}
        overall = sum(WEIGHTS[d] * s for d, s in means.items()) / sum(WEIGHTS[d] for d in means)
        assert gold[key] == pytest.approx(overall), key
    assert set(gold) == set(expected)


def test_fact_check_run(spark):
    rows = fact_check_run(silver(spark, scorecard_lines())).collect()
    assert len(rows) == 8
    r = next(x for x in rows if x.run_id == "r2" and x.rule_key == "u1")
    assert r.date_key == 20261228 and r.duration_seconds == pytest.approx(1.5)
    assert r.check_score == pytest.approx(100 * (1 - 28 / 1200))


ISSUE_COLS = [("id", "string"), ("dataset_id", "string"), ("severity", "string"), ("status", "string"),
              ("origin", "string"), ("owner_person_id", "string"), ("assignee_person_id", "string"),
              ("created_at", "timestamp"), ("sla_due_at", "timestamp"), ("resolved_at", "timestamp"),
              ("servicenow_ref", "string")]


def test_fact_data_issue_resolution_and_sla(spark):
    c = datetime(2026, 12, 21, 9, 0)
    issues = values_df(spark, ISSUE_COLS, [
        ("DQ-1040", "d1", "CRITICAL", "RESOLVED", "CHECK", "p-owner", None, c, datetime(2026, 12, 21, 13), datetime(2026, 12, 21, 12, 30), "INC1"),
        ("DQ-1041", "d1", "CRITICAL", "CLOSED", "CHECK", "p-owner", None, c, datetime(2026, 12, 21, 13), datetime(2026, 12, 22, 9), None),
        ("DQ-1042", "d1", "CRITICAL", "INVESTIGATING", "CHECK", "p-owner", "p-eng", c, datetime(2026, 12, 21, 13), None, None),
        ("DQ-1043", "d2", "LOW", "OPEN", "MANUAL", "p-owner", None, c, datetime(2027, 1, 5), None, None),
    ])
    out = {r.issue_id: r for r in fact_data_issue(issues, datetime(2026, 12, 28)).collect()}
    assert out["DQ-1040"].resolution_hours == 3.5 and not out["DQ-1040"].past_sla and not out["DQ-1040"].is_open
    assert out["DQ-1041"].resolution_hours == 24.0 and out["DQ-1041"].past_sla
    assert out["DQ-1042"].resolution_hours is None and out["DQ-1042"].past_sla and out["DQ-1042"].is_open
    assert not out["DQ-1043"].past_sla and out["DQ-1043"].created_date_key == 20261221


PROFILE_COLS = [("id", "string"), ("qualified_name", "string"), ("name", "string"), ("domain_code", "string"),
                ("owner_person_id", "string"), ("steward_person_id", "string"), ("owner_team", "string"),
                ("source_system", "string"), ("layer", "string"), ("asset_type", "string"),
                ("classification", "string"), ("certification_status", "string"), ("freshness_sla_hours", "double")]


def profile(id_, cert="CERTIFIED", owner="p-owner"):
    return (id_, f"gold.{id_}", id_, "FIN", owner, "p-steward", "Finance Data", "Databricks", "gold", "table",
            "INTERNAL", cert, 2.0)


def test_scd2_dim_dataset(spark):
    t1, t2, t3 = datetime(2026, 12, 1), datetime(2026, 12, 2), datetime(2026, 12, 3)
    v1 = scd2_dim_dataset(None, values_df(spark, PROFILE_COLS, [profile("a"), profile("b")]), t1).localCheckpoint()
    rows = v1.collect()
    assert len(rows) == 2 and all(r.is_current and r.valid_from == t1 and r.valid_to == None for r in rows)

    # unchanged input -> identical dimension
    same = scd2_dim_dataset(v1, values_df(spark, PROFILE_COLS, [profile("a"), profile("b")]), t2).localCheckpoint()
    assert sorted((r.dataset_sk, r.valid_from) for r in same.collect()) == sorted((r.dataset_sk, r.valid_from) for r in rows)

    # a suspended (tracked change), b removed, c new
    v2 = scd2_dim_dataset(same, values_df(spark, PROFILE_COLS, [profile("a", cert="SUSPENDED"), profile("c")]), t3)
    got = sorted((r.dataset_id, r.certification_status, r.valid_from, r.valid_to, r.is_current) for r in v2.collect())
    assert got == [
        ("a", "CERTIFIED", t1, t3, False),
        ("a", "SUSPENDED", t3, None, True),
        ("b", "CERTIFIED", t1, t3, False),
        ("c", "CERTIFIED", t3, None, True),
    ]
    assert v2.select("dataset_sk").distinct().count() == 4
    # a later run keeps closed history untouched
    v3 = scd2_dim_dataset(v2.localCheckpoint(),
                          values_df(spark, PROFILE_COLS, [profile("a", cert="SUSPENDED"), profile("c")]),
                          datetime(2026, 12, 4))
    assert v3.count() == 4 and v3.where("is_current").count() == 2


def test_dim_date(spark):
    d = dim_date(spark, "2026-12-30", "2027-01-02").collect()
    assert [r.date_key for r in d] == [20261230, 20261231, 20270101, 20270102]
    assert d[0].day_name == "Wednesday" and d[3].is_weekend and d[2].year == 2027 and d[2].quarter == 1


def test_dim_rule_falls_back_to_check_results(spark):
    rows = dim_rule(None, silver(spark, scorecard_lines())).collect()
    assert sorted(r.rule_key for r in rows) == ["a1", "c1", "c2", "t1", "u1", "v1"]
