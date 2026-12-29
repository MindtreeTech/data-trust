from datetime import datetime

from helpers import T0, bronze_df, line, lines_df

from datatrust_lakehouse.bronze import (new_rows, parse_check_results, snapshot_changes, snapshot_rows)
from datatrust_lakehouse.silver import entity
from datatrust_lakehouse.sparkutil import values_df


def test_parse_engine_jsonl(spark):
    df = bronze_df(spark, [line(status="FAILED", failed=28, total=1200,
                                sample=[{"tax_id": "1", "n": 2, "email": "***"}, {"tax_id": "2"}])])
    (r,) = df.collect()
    assert (r.run_id, r.rule_key, r.status, r.failed_row_count, r.total_row_count) == ("run-1", "fin.a.b", "FAILED", 28, 1200)
    assert r.finished_at == datetime(2026, 12, 28, 6, 0, 1)
    assert r.sample_row_count == 2          # samples are counted, not copied (30-day expiry)
    assert "masked_sample" not in df.columns and "maskedSample" not in df.columns
    assert r.run_date.isoformat() == "2026-12-28" and r._ingested_at == T0
    assert r.blocks_publication is True and r._source_file.endswith("run-1.jsonl")


def test_corrupt_and_duplicate_lines(spark):
    df = parse_check_results(lines_df(spark, [line(), line(), "{not json", '{"runId": "r"}']), T0)
    assert df.count() == 1


def test_new_rows_is_idempotent(spark):
    first = bronze_df(spark, [line(key="a"), line(key="b")])
    again = bronze_df(spark, [line(key="a"), line(key="b"), line(key="c")])
    assert [r.rule_key for r in new_rows(again, first, ["run_id", "rule_key"]).collect()] == ["c"]
    assert new_rows(first, None, ["run_id", "rule_key"]).count() == 2


def _profiles(spark, rows):
    return values_df(spark, [("id", "string"), ("qualified_name", "string"), ("certification_status", "string"),
                             ("row_count", "bigint")], rows)


def test_snapshot_changes_upsert_and_delete(spark):
    t1, t2, t3 = datetime(2026, 12, 1), datetime(2026, 12, 2), datetime(2026, 12, 3)
    v1 = snapshot_rows(_profiles(spark, [("d1", "gold.a", "CERTIFIED", 10), ("d2", "gold.b", "IN_REVIEW", 5)]),
                       "dataset_profile")
    snap = snapshot_changes(v1, None, "dataset_profile", t1).localCheckpoint()
    assert snap.count() == 2 and {r.op for r in snap.collect()} == {"U"}

    # unchanged -> nothing to append
    assert snapshot_changes(v1, snap, "dataset_profile", t2).count() == 0

    # d1 suspended, d2 removed, d3 added
    v2 = snapshot_rows(_profiles(spark, [("d1", "gold.a", "SUSPENDED", 10), ("d3", "gold.c", "NOT_CERTIFIED", 1)]),
                       "dataset_profile")
    ch = snapshot_changes(v2, snap, "dataset_profile", t3)
    got = sorted((r.entity_id, r.op) for r in ch.collect())
    assert got == [("d1", "U"), ("d2", "D"), ("d3", "U")]

    # Silver sees the current state only
    current = entity(snap.unionByName(ch), "dataset_profile")
    rows = {r.id: r for r in current.collect()}
    assert set(rows) == {"d1", "d3"}
    assert rows["d1"].certification_status == "SUSPENDED" and rows["d1"].row_count == 10


def test_snapshot_identity_for_keyless_entities(spark):
    scores = values_df(spark, [("dataset_id", "string"), ("score_date", "date"), ("overall", "double")],
                       [("d1", datetime(2026, 12, 1).date(), 93.5)])
    (r,) = snapshot_rows(scores, "quality_score").collect()
    assert r.entity_id == "d1|2026-12-01"


def test_person_snapshot_drops_personal_columns(spark):
    people = values_df(spark, [("id", "string"), ("display_name", "string"), ("email", "string"), ("team", "string"),
                               ("entra_oid", "string")], [("p-owner", "F. Owner", "f@x.example", "Finance", "oid")])
    (r,) = snapshot_rows(people, "person").collect()
    assert "email" not in r.payload_json and "entra_oid" not in r.payload_json and "Finance" in r.payload_json
