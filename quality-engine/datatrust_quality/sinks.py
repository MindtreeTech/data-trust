"""Bronze JSONL and blocked-publication control files under LAKE_ROOT (CONTRACT section 7).

    ${LAKE_ROOT}/bronze/check_results/run_date=YYYY-MM-DD/<runId>.jsonl   one JSON line per check result
    ${LAKE_ROOT}/control/blocked/<dataset>.json                          present while a blocking rule fails

Local paths and Databricks /Volumes or /dbfs paths are plain files; abfss:// paths go through dbutils.fs.
"""
from __future__ import annotations

import json
import os
from datetime import datetime
from typing import Any


class Storage:
    def write_text(self, path: str, text: str) -> None: ...
    def delete(self, path: str) -> bool: ...
    def exists(self, path: str) -> bool: ...


class LocalStorage(Storage):
    def write_text(self, path: str, text: str) -> None:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = f"{path}.tmp"
        with open(tmp, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(text)
        os.replace(tmp, path)  # atomic: readers never see half a file

    def delete(self, path: str) -> bool:
        try:
            os.remove(path)
            return True
        except FileNotFoundError:
            return False

    def exists(self, path: str) -> bool:
        return os.path.exists(path)


class DbutilsStorage(Storage):  # pragma: no cover - Databricks only
    def __init__(self, dbutils: Any):
        self.fs = dbutils.fs

    def write_text(self, path: str, text: str) -> None:
        self.fs.put(path, text, overwrite=True)

    def delete(self, path: str) -> bool:
        return bool(self.fs.rm(path))

    def exists(self, path: str) -> bool:
        try:
            self.fs.ls(path)
            return True
        except Exception:  # noqa: BLE001
            return False


def storage_for(root: str) -> Storage:
    if root.startswith(("abfss://", "dbfs:/", "s3://", "gs://")):  # pragma: no cover
        from pyspark.dbutils import DBUtils  # noqa: PLC0415
        from pyspark.sql import SparkSession  # noqa: PLC0415
        return DbutilsStorage(DBUtils(SparkSession.builder.getOrCreate()))
    return LocalStorage()


def _join(root: str, *parts: str) -> str:
    if "://" in root or root.startswith("dbfs:"):
        return "/".join([root.rstrip("/"), *parts])
    return os.path.join(root, *parts)


class LakeSink:
    def __init__(self, lake_root: str, storage: Storage | None = None):
        self.root = lake_root
        self.storage = storage or storage_for(lake_root)

    def bronze_path(self, run_id: str, run_date: datetime) -> str:
        return _join(self.root, "bronze", "check_results", f"run_date={run_date:%Y-%m-%d}", f"{run_id}.jsonl")

    def write_bronze(self, run_id: str, run_date: datetime, lines: list[dict]) -> str:
        path = self.bronze_path(run_id, run_date)
        text = "".join(json.dumps(line, ensure_ascii=False, sort_keys=True) + "\n" for line in lines)
        self.storage.write_text(path, text)
        return path

    def blocked_path(self, dataset: str) -> str:
        return _join(self.root, "control", "blocked", f"{dataset}.json")

    def block(self, dataset: str, run_id: str, at: datetime, rule_keys: list[str]) -> str:
        path = self.blocked_path(dataset)
        record = {"dataset": dataset, "blocked": True, "runId": run_id,
                  "blockedAt": at.strftime("%Y-%m-%dT%H:%M:%SZ"), "rules": sorted(rule_keys),
                  "reason": "A critical rule with blocks_publication failed; do not publish to Gold."}
        self.storage.write_text(path, json.dumps(record, indent=2) + "\n")
        return path

    def unblock(self, dataset: str) -> bool:
        return self.storage.delete(self.blocked_path(dataset))

    def is_blocked(self, dataset: str) -> bool:
        return self.storage.exists(self.blocked_path(dataset))
