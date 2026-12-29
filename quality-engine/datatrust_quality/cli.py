"""dt-quality: DataTrust quality engine command line.

    dt-quality validate             validate quality-rules/*.yml against schema.json (CI)
    dt-quality test-rules           run every rule on its valid and invalid test data (CI, design 'Quality rule' tests)
    dt-quality run [--once] [--dry-run]
                                    run the engine loop (every ENGINE_INTERVAL_SECONDS) or one cycle;
                                    --dry-run skips the API (no sync, no posting) but still writes Bronze
    dt-quality                      same as `dt-quality run`
"""
from __future__ import annotations

import argparse
import json
import logging
import os
import runpy
import signal
import sys
import threading
from pathlib import Path

from .config import Settings
from .rules import RuleValidationError, load_rules

log = logging.getLogger("datatrust_quality")


def _setup_logging() -> None:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO"),
                        format="%(asctime)s %(levelname)s %(name)s %(message)s", stream=sys.stdout)


def cmd_validate(s: Settings) -> int:
    try:
        datasets = load_rules(s.rules_dir)
    except RuleValidationError as exc:
        print(exc, file=sys.stderr)
        return 1
    n = sum(len(d.rules) for d in datasets)
    print(f"{len(datasets)} rule files, {n} rules valid ({s.rules_dir})")
    return 0


def cmd_test_rules(s: Settings) -> int:
    from .engine import utcnow  # noqa: PLC0415
    from .fixtures import check_all  # noqa: PLC0415
    from .gx_runner import GxRunner  # noqa: PLC0415
    try:
        datasets = load_rules(s.rules_dir)
    except RuleValidationError as exc:
        print(exc, file=sys.stderr)
        return 1
    problems = check_all(datasets, GxRunner("pandas"), utcnow())
    n = sum(len(d.rules) for d in datasets)
    for p in problems:
        print("FAIL", p, file=sys.stderr)
    print(f"{n} rules tested on valid and invalid data: {len(problems)} problem(s)")
    return 1 if problems else 0


def ensure_estate_files(target: str) -> None:
    """The estate volume is empty at first start: generate the synthetic file sources (estate/files)."""
    candidates = [os.environ.get("ESTATE_GENERATOR", ""), "/app/estate/files/generate_files.py",
                  str(Path(__file__).resolve().parents[2] / "estate" / "files" / "generate_files.py")]
    script = next((c for c in candidates if c and os.path.isfile(c)), None)
    if script is None:
        log.warning("estate file generator not found; file sources may be missing")
        return
    try:
        mod = runpy.run_path(script)
        for path in mod["generate"](target):
            log.info("generated estate file %s", path)
    except Exception:  # noqa: BLE001
        log.exception("estate file generation failed")


def build_engine(s: Settings, dry_run: bool):
    from .api import (DataTrustClient, DevTokenProvider, ManagedIdentityTokenProvider, RetryPolicy,  # noqa: PLC0415
                      service_credential_provider)
    from .engine import Engine  # noqa: PLC0415
    from .frames import PandasLoader, SparkLoader, mssql_engine  # noqa: PLC0415
    from .gx_runner import GxRunner  # noqa: PLC0415
    from .sinks import LakeSink  # noqa: PLC0415

    if s.mode == "databricks":  # pragma: no cover
        from pyspark.sql import SparkSession  # noqa: PLC0415
        loader = SparkLoader(SparkSession.builder.getOrCreate(), s.estate_catalog, s.estate_files)
        gx_runner = GxRunner("spark")
    else:
        ensure_estate_files(s.estate_files)
        loader = PandasLoader(mssql_engine(s.db_host, s.db_port, s.estate_db, s.estate_user, s.estate_password),
                              s.estate_files)
        gx_runner = GxRunner("pandas")
    client = None
    if not dry_run:
        policy = RetryPolicy(max_elapsed=s.startup_timeout_seconds)
        if s.auth == "dev":
            tokens = DevTokenProvider(s.api_url, s.dev_persona, policy=policy, timeout=s.http_timeout_seconds,
                                      prefix=s.api_prefix)
        elif s.auth == "service-credential":  # pragma: no cover - Databricks
            tokens = service_credential_provider(s.service_credential, s.api_audience)
        else:
            tokens = ManagedIdentityTokenProvider(s.api_audience, os.environ.get("AZURE_CLIENT_ID"))
        client = DataTrustClient(s.api_url, tokens, prefix=s.api_prefix, policy=policy,
                                 timeout=s.http_timeout_seconds)
    return Engine(s, loader, gx_runner, LakeSink(s.lake_root), client)


def cmd_run(s: Settings, once: bool, dry_run: bool) -> int:
    engine = build_engine(s, dry_run)
    stop = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            signal.signal(sig, lambda *_: stop.set())
        except (ValueError, OSError):  # not in main thread (e.g. Databricks notebook)
            pass
    while True:
        try:
            summary = engine.run_once()
            print(json.dumps({"runId": summary.run_id, "counts": summary.counts(), "blocked": summary.blocked,
                              "issuesCreated": (summary.response or {}).get("issuesCreated", []),
                              "bronze": summary.bronze_path}), flush=True)
            failed = False
        except RuleValidationError as exc:
            log.error("%s", exc)
            return 1
        except Exception:  # noqa: BLE001
            log.exception("engine cycle failed")
            failed = True
        if once:
            return 1 if failed else 0
        if stop.wait(s.interval_seconds):
            return 0


def main(argv: list[str] | None = None) -> int:
    _setup_logging()
    parser = argparse.ArgumentParser(prog="dt-quality", description="DataTrust quality engine")
    parser.add_argument("--rules-dir", help="quality-rules folder (default: RULES_DIR or nearest quality-rules)")
    sub = parser.add_subparsers(dest="command")
    sub.add_parser("validate", help="validate rule files")
    sub.add_parser("test-rules", help="run each rule on its valid and invalid test data")
    run = sub.add_parser("run", help="run the engine")
    for p in (parser, run):
        p.add_argument("--once", action="store_true", help="run one cycle and exit")
        p.add_argument("--dry-run", action="store_true", help="do not call the DataTrust API")
    args = parser.parse_args(argv)
    s = Settings.from_env()
    if args.rules_dir:
        from dataclasses import replace  # noqa: PLC0415
        s = replace(s, rules_dir=args.rules_dir)
    if args.command == "validate":
        return cmd_validate(s)
    if args.command == "test-rules":
        return cmd_test_rules(s)
    return cmd_run(s, once=args.once, dry_run=args.dry_run)


if __name__ == "__main__":
    sys.exit(main())
