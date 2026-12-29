import pytest
from helpers import T0, bronze_df, datasets_df, line

from datatrust_lakehouse.silver import score_expr, standardise_check_results
from datatrust_lakehouse.sparkutil import values_df


@pytest.mark.parametrize("status, failed, total, score", [
    ("PASSED", None, None, 100.0), ("FAILED", 28, 1200, 100.0 * (1 - 28 / 1200)), ("FAILED", 5, 0, 0.0),
    ("FAILED", None, None, 0.0), ("FAILED", 300, 100, 0.0), ("ERROR", 1, 10, 0.0)])
def test_check_score_matches_contract(spark, status, failed, total, score):
    df = values_df(spark, [("status", "string"), ("failed_row_count", "bigint"), ("total_row_count", "bigint")],
                   [(status, failed, total)])
    assert df.select(score_expr().alias("s")).first().s == pytest.approx(score)


def test_standardise_links_dataset_and_drops_samples(spark):
    b = bronze_df(spark, [line(key="a", status="FAILED", failed=1, total=4, sample=[{"x": "1"}]),
                          line(key="b", dataset="gold.unknown")])
    later = bronze_df(spark, [line(key="a", status="FAILED", failed=2, total=4)],
                      ingested_at=T0.replace(hour=7))
    s = standardise_check_results(b.unionByName(later), datasets_df(spark, [("uuid-1", "gold.fact_vendor_spend", "CERTIFIED")]))
    rows = {r.rule_key: r for r in s.collect()}
    assert len(rows) == 2
    assert rows["a"].dataset_id == "uuid-1" and rows["a"].failed_row_count == 2   # latest ingest wins
    assert rows["a"].check_score == 50.0 and rows["a"].had_failure_sample is False
    assert rows["b"].dataset_id is None and rows["b"].dataset_qualified_name == "gold.unknown"
    assert not any("sample" in c and c != "had_failure_sample" for c in s.columns)
    assert rows["a"].check_date.isoformat() == "2026-12-28"


def test_unknown_status_becomes_error(spark):
    s = standardise_check_results(bronze_df(spark, [line(status="weird")]), None)
    assert s.first().status == "ERROR" and s.first().check_score == 0.0
