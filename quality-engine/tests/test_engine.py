"""End-to-end engine cycle on a small sqlite 'estate' (schemas attached as fin/proc), with the API mocked."""
import json
import runpy
import shutil
from datetime import datetime, timedelta, timezone

import pandas as pd
import pytest
import responses
import sqlalchemy as sa

from conftest import REPO, RULES_DIR
from datatrust_quality.api import DataTrustClient, DevTokenProvider, RetryPolicy
from datatrust_quality.config import Settings
from datatrust_quality.engine import Engine
from datatrust_quality.frames import PandasLoader
from datatrust_quality.sinks import LakeSink

BASE = "http://backend:8080"
NOW = datetime(2026, 12, 28, 6, 0, tzinfo=timezone.utc)
GEN = runpy.run_path(str(REPO / "estate" / "files" / "generate_files.py"))


def naive(ts):
    return ts.replace(tzinfo=None)


@pytest.fixture
def estate(tmp_path):
    eng = sa.create_engine(f"sqlite:///{(tmp_path / 'main.db').as_posix()}")

    @sa.event.listens_for(eng, "connect")
    def attach(dbapi_conn, _):
        for schema in ("fin", "proc"):
            dbapi_conn.execute(f"ATTACH DATABASE '{(tmp_path / schema).as_posix()}.db' AS {schema}")

    n = 300
    lines = pd.DataFrame({
        "invoice_line_id": range(1, n + 1), "invoice_id": [f"INV-{i // 3}" for i in range(n)],
        "line_no": [i % 3 + 1 for i in range(n)], "vendor_id": "V10001", "currency_code": "AUD",
        "amount": [100.0 + i for i in range(n)], "tax_amount": [10.0 + i / 10 for i in range(n)],
        "loaded_at": naive(NOW - timedelta(hours=3, minutes=12)),
    })
    spend = lines.drop(columns=["line_no"]).assign(loaded_at=naive(NOW - timedelta(minutes=45)))
    ledger = pd.DataFrame({"fiscal_period": ["202612"], "amount": [round(spend["amount"].sum() / 0.9966, 2)]})
    vendors = pd.DataFrame({
        "vendor_id": [f"V{10000 + i}" for i in range(1, 115)],
        "vendor_name": [f"Vendor {i}" for i in range(1, 115)],
        "tax_id": [f"510{i:08d}" for i in range(1, 101)] + [f"510{i:08d}" for i in range(1, 15)],
        "country_code": "AU", "payment_terms_days": 30,
        "contact_email": [f"accounts{i}@vendor.example.com" for i in range(1, 115)],
        "loaded_at": naive(NOW - timedelta(hours=5)),
    })
    with eng.begin() as conn:
        lines.to_sql("sap_invoice_line", conn, schema="fin", index=False)
        spend.to_sql("fact_vendor_spend", conn, schema="fin", index=False)
        ledger.to_sql("sap_ledger_totals", conn, schema="fin", index=False)
        vendors.to_sql("dim_vendor", conn, schema="proc", index=False)
    files = tmp_path / "estate"
    GEN["generate"](str(files))
    return eng, files


@pytest.fixture
def rules(tmp_path):
    d = tmp_path / "rules"
    (d / "fin").mkdir(parents=True)
    (d / "proc").mkdir()
    shutil.copy(RULES_DIR / "schema.json", d)
    for rel in ("fin/fact_vendor_spend.yml", "fin/sap_invoice_line.yml", "proc/dim_vendor.yml",
                "proc/vendor_files.yml"):
        shutil.copy(RULES_DIR / rel, d / rel)
    return d


def make_engine(tmp_path, estate, rules, with_client=True):
    eng, files = estate
    s = Settings(rules_dir=str(rules), lake_root=str(tmp_path / "lake"), estate_files=str(files),
                 git_commit="abc123", api_url=BASE)
    clock = {"t": 0.0}
    policy = RetryPolicy(max_elapsed=5, base=0.5, cap=1, sleep=lambda d: clock.__setitem__("t", clock["t"] + d),
                         clock=lambda: clock["t"])
    client = DataTrustClient(BASE, DevTokenProvider(BASE, policy=policy), policy=policy) if with_client else None
    return Engine(s, PandasLoader(eng, str(files)), _gx(), LakeSink(s.lake_root), client, clock=lambda: NOW)


_GX = {}


def _gx():
    if "r" not in _GX:
        from datatrust_quality.gx_runner import GxRunner
        _GX["r"] = GxRunner("pandas")
    return _GX["r"]


def mock_api(block=("gold.fact_vendor_spend", "gold.dim_vendor"), check_status=200):
    responses.add(responses.POST, f"{BASE}/api/v1/auth/dev-token", json={"token": "tok", "expiresAt": "2099-01-01T00:00:00Z"})
    responses.add(responses.POST, f"{BASE}/api/v1/rules/sync", json={"created": 21, "versioned": 0, "deactivated": 0, "unchanged": 0})
    responses.add(responses.GET, f"{BASE}/api/v1/rules", json=[{"ruleKey": "proc.vendor.tax_id_unique", "version": 2, "active": True}])
    responses.add(responses.POST, f"{BASE}/api/v1/check-runs", status=check_status,
                  json={"accepted": 21, "blockPublication": list(block), "issuesCreated": ["DQ-1043"]})


def posted(path):
    return json.loads(next(c for c in responses.calls if c.request.url.endswith(path)).request.body)


@responses.activate
def test_full_cycle_reproduces_scorecard(tmp_path, estate, rules):
    mock_api()
    summary = make_engine(tmp_path, estate, rules).run_once()

    sync = posted("/rules/sync")
    assert sync["gitCommit"] == "abc123" and len(sync["rules"]) == 23

    body = posted("/check-runs")
    assert body["runId"] == summary.run_id and len(body["results"]) == 23
    by_key = {r["ruleKey"]: r for r in body["results"]}
    assert by_key["fin.vendor_spend.total_matches_ledger"]["status"] == "FAILED"
    assert by_key["fin.vendor_spend.total_matches_ledger"]["resultText"] == "0.34% difference"
    assert by_key["fin.sap_invoice_line.late_data_2h"]["resultText"] == "3 h 12 min"
    tax = by_key["proc.vendor.tax_id_unique"]
    assert tax["resultText"] == "14 duplicates" and tax["ruleVersion"] == 2
    assert all(s["contact_email"] == "***" for s in tax["maskedSample"]) and 0 < len(tax["maskedSample"]) <= 20
    files = by_key["proc.vendor_files.vendor_id_present"]
    assert files["status"] == "FAILED" and files["resultText"] == "3 missing"
    assert all(s["bank_bsb"].startswith("sha256:") for s in files["maskedSample"])
    assert by_key["fin.vendor_spend.invoice_id_not_null"]["status"] == "PASSED"
    assert by_key["fin.vendor_spend.rows_match_sap"]["status"] == "PASSED"
    assert all(r["status"] != "ERROR" for r in body["results"]), [r for r in body["results"] if r["status"] == "ERROR"]

    # Bronze JSONL
    bronze = tmp_path / "lake" / "bronze" / "check_results" / "run_date=2026-12-28" / f"{summary.run_id}.jsonl"
    lines = [json.loads(x) for x in bronze.read_text(encoding="utf-8").splitlines()]
    assert len(lines) == 23 and all(x["runId"] == summary.run_id and x["posted"] for x in lines)
    assert {"dimension", "severity", "checkScore", "blocksPublication"} <= set(lines[0])

    # control files
    blocked = tmp_path / "lake" / "control" / "blocked"
    assert sorted(p.name for p in blocked.iterdir()) == ["gold.dim_vendor.json", "gold.fact_vendor_spend.json"]
    rec = json.loads((blocked / "gold.fact_vendor_spend.json").read_text())
    assert rec["rules"] == ["fin.vendor_spend.total_matches_ledger"] and rec["runId"] == summary.run_id
    assert summary.response["issuesCreated"] == ["DQ-1043"]


@responses.activate
def test_dataset_is_unblocked_when_blocking_rules_pass(tmp_path, estate, rules):
    eng, _ = estate
    mock_api()
    make_engine(tmp_path, estate, rules).run_once()
    with eng.begin() as conn:  # fix the vendor master
        conn.execute(sa.text("DELETE FROM proc.dim_vendor WHERE rowid > 100"))
    responses.reset()
    mock_api(block=("gold.fact_vendor_spend",))
    summary = make_engine(tmp_path, estate, rules).run_once()
    assert summary.unblocked == ["gold.dim_vendor"]
    blocked = tmp_path / "lake" / "control" / "blocked"
    assert [p.name for p in blocked.iterdir()] == ["gold.fact_vendor_spend.json"]


def test_dry_run_writes_bronze_and_local_blocks(tmp_path, estate, rules):
    summary = make_engine(tmp_path, estate, rules, with_client=False).run_once()
    assert summary.posted is False and summary.sync is None
    assert summary.blocked == ["gold.dim_vendor", "gold.fact_vendor_spend"]
    assert summary.counts()["FAILED"] >= 4
    line = json.loads(open(summary.bronze_path, encoding="utf-8").readline())
    assert line["posted"] is False and line["ruleVersion"] is None


@responses.activate
def test_post_failure_keeps_results_in_bronze(tmp_path, estate, rules):
    mock_api(check_status=500)
    with pytest.raises(Exception):
        make_engine(tmp_path, estate, rules).run_once()
    (path,) = list((tmp_path / "lake" / "bronze" / "check_results").rglob("*.jsonl"))
    assert all(not json.loads(x)["posted"] for x in path.read_text(encoding="utf-8").splitlines())


def test_missing_source_gives_error_results(tmp_path, estate, rules):
    eng, _ = estate
    with eng.begin() as conn:
        conn.execute(sa.text("DROP TABLE fin.sap_invoice_line"))
    summary = make_engine(tmp_path, estate, rules, with_client=False).run_once()
    errors = [r for r in summary.results if r.status == "ERROR"]
    assert {r.rule.dataset for r in errors} == {"silver.sap_invoice_line", "gold.fact_vendor_spend"}
    rows_match = next(r for r in errors if r.rule.key == "fin.vendor_spend.rows_match_sap")
    assert "Check error" in rows_match.result_text
    assert all(r.score == 0 for r in errors)


def test_estate_file_generator(tmp_path):
    written = GEN["generate"](str(tmp_path))
    csv_path = tmp_path / "vendor" / "vendor_files.csv"
    assert str(csv_path) in written
    df = PandasLoader(None, str(tmp_path)).file("vendor/vendor_files.csv")
    assert len(df) == 600 and df["vendor_id"].isna().sum() == 3
    assert df["bank_bsb"].str.len().eq(6).all()  # read as text: leading zeros kept
    assert GEN["generate"](str(tmp_path)) == []  # existing files are kept
    with pytest.raises(ValueError):
        PandasLoader(None, str(tmp_path)).file("../secret.csv")
