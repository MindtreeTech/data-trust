import json
import os

from datatrust_lakehouse.cli import BLOCKED_EXIT, main


def test_publish_check(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("LAKE_ROOT", str(tmp_path))
    assert main(["publish-check", "gold.fact_vendor_spend"]) == 0
    os.makedirs(tmp_path / "control" / "blocked")
    (tmp_path / "control" / "blocked" / "gold.fact_vendor_spend.json").write_text(
        json.dumps({"dataset": "gold.fact_vendor_spend", "rules": ["fin.vendor_spend.total_matches_ledger"], "runId": "r1"}))
    assert main(["publish-check", "gold.fact_vendor_spend"]) == BLOCKED_EXIT
    assert "total_matches_ledger" in capsys.readouterr().out


def test_settings_jdbc_url(monkeypatch):
    from datatrust_lakehouse.config import Settings
    monkeypatch.delenv("DATABRICKS_RUNTIME_VERSION", raising=False)
    monkeypatch.setenv("DT_DB_HOST", "sqlserver")
    s = Settings.from_env()
    assert s.mode == "local" and s.db_auth == "sql" and s.db_user == "dt_lake"
    assert s.jdbc_url().startswith("jdbc:sqlserver://sqlserver:1433;databaseName=DataTrust;encrypt=false")
    monkeypatch.setenv("LAKEHOUSE_MODE", "databricks")
    d = Settings.from_env()
    assert d.db_auth == "service-credential" and "encrypt=true" in d.jdbc_url()


def test_landing_purge(tmp_path):
    from datetime import datetime

    from datatrust_lakehouse.config import Settings
    from datatrust_lakehouse.jobs import purge_landing
    from datatrust_lakehouse.tables import Lake
    base = tmp_path / "bronze" / "check_results"
    for d in ("run_date=2026-11-01", "run_date=2026-12-27"):
        os.makedirs(base / d)
    lake = Lake(None, Settings(lake_root=str(tmp_path)))
    assert purge_landing(lake, datetime(2026, 12, 28)) == 1
    assert os.listdir(base) == ["run_date=2026-12-27"]
    assert lake.name("gold", "fact_check_run") == f"delta.`{tmp_path}/gold/tables/fact_check_run`"
