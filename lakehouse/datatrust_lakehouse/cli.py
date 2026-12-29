"""dt-lakehouse: DataTrust metadata lakehouse jobs.

    dt-lakehouse [--once] [--stage bronze,silver,gold,checks] [--retention]
        run all stages every LAKEHOUSE_INTERVAL_SECONDS (or once); retention (2-year Bronze, VACUUM, 30-day landing
        purge) runs with --retention, and in the loop once a day
    dt-lakehouse publish-check <dataset>
        exit 3 if ${LAKE_ROOT}/control/blocked/<dataset>.json exists (a critical rule blocks publication to Gold)
"""
from __future__ import annotations

import argparse
import json
import logging
import os
import signal
import sys
import threading
import time

from .config import Settings

log = logging.getLogger("datatrust_lakehouse")
BLOCKED_EXIT = 3
SCHEDULED_TRIGGERS = {"periodic", "cron", "scheduled"}


def blocked_record(lake_root: str, dataset: str) -> dict | None:
    path = os.path.join(lake_root, "control", "blocked", f"{dataset}.json")
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def cmd_publish_check(s: Settings, dataset: str) -> int:
    rec = blocked_record(s.lake_root, dataset)
    if rec:
        print(f"BLOCKED {dataset}: rules {', '.join(rec.get('rules', []))} failed in run {rec.get('runId')}")
        return BLOCKED_EXIT
    print(f"OK {dataset}: no blocking failures")
    return 0


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO"),
                        format="%(asctime)s %(levelname)s %(name)s %(message)s", stream=sys.stdout)
    p = argparse.ArgumentParser(prog="dt-lakehouse", description="DataTrust lakehouse jobs")
    p.add_argument("command", nargs="?", default="run", choices=["run", "publish-check"])
    p.add_argument("dataset", nargs="?")
    p.add_argument("--once", action="store_true")
    p.add_argument("--stage", default="bronze,silver,gold,checks")
    p.add_argument("--retention", action="store_true")
    p.add_argument("--trigger", default="", help="Databricks {{job.trigger.type}}: retention runs on scheduled runs")
    args = p.parse_args(argv)
    s = Settings.from_env()
    if args.command == "publish-check":
        if not args.dataset:
            p.error("publish-check needs a dataset")
        return cmd_publish_check(s, args.dataset)

    from . import jobs  # noqa: PLC0415
    from .spark import build_session  # noqa: PLC0415
    stages = tuple(x.strip() for x in args.stage.split(",") if x.strip())
    unknown = set(stages) - set(jobs.STAGES)
    if unknown:
        p.error(f"unknown stage(s): {', '.join(sorted(unknown))}")
    spark = build_session(s)
    stop = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            signal.signal(sig, lambda *_: stop.set())
        except (ValueError, OSError):
            pass
    last_retention = 0.0
    while True:
        retention = (args.retention or args.trigger.lower() in SCHEDULED_TRIGGERS
                     or (not args.once and time.time() - last_retention > 86400))
        try:
            jobs.run(spark, s, stages, retention=retention)
            if retention:
                last_retention = time.time()
            ok = True
        except Exception:  # noqa: BLE001
            log.exception("lakehouse run failed")
            ok = False
        if args.once:
            return 0 if ok else 1
        if stop.wait(s.interval_seconds):
            return 0


if __name__ == "__main__":
    sys.exit(main())
