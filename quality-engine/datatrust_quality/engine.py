"""One engine cycle (CONTRACT section 7):
validate rules -> POST /rules/sync -> run each rule -> mask samples -> POST /check-runs -> Bronze JSONL -> control files.
"""
from __future__ import annotations

import logging
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Callable

from . import checks
from .frames import wrap
from .masking import mask_rows
from .results import CheckResult, check_runs_payload, error_result, from_outcome, local_block_list
from .rules import DatasetRules, Rule, load_rules, resolve_git_commit, sync_payload

log = logging.getLogger(__name__)


def utcnow() -> datetime:
    return datetime.now(timezone.utc)


def new_run_id(now: datetime) -> str:
    return f"run-{now:%Y%m%dT%H%M%SZ}-{uuid.uuid4().hex[:8]}"


def evaluate_rule(rule: Rule, ds: DatasetRules, df: Any, reference: Callable[[str], Any], gx_runner: Any,
                  now: datetime, sample_rows: int = 20, clock: Callable[[], datetime] = utcnow) -> CheckResult:
    """Run one rule on an already-loaded dataframe. Never raises: failures to run become ERROR results."""
    started = clock()
    try:
        if rule.is_custom:
            outcome = checks.run_custom(rule, wrap(df), lambda t: wrap(reference(t)), now)
        else:
            outcome = gx_runner.validate(rule, df, sample_rows)
        outcome.sample = mask_rows(outcome.sample, ds.mask_columns, ds.hash_columns, sample_rows)
        return from_outcome(rule, outcome, started, clock())
    except Exception as exc:  # noqa: BLE001 - one bad rule must not stop the run
        log.exception("rule %s errored", rule.key)
        return error_result(rule, exc, started, clock())


@dataclass
class RunSummary:
    run_id: str
    results: list[CheckResult]
    sync: dict | None = None
    response: dict | None = None
    blocked: list[str] = field(default_factory=list)
    unblocked: list[str] = field(default_factory=list)
    bronze_path: str | None = None
    posted: bool = False

    def counts(self) -> dict[str, int]:
        out = {"PASSED": 0, "FAILED": 0, "ERROR": 0}
        for r in self.results:
            out[r.status] += 1
        return out


class Engine:
    def __init__(self, settings: Any, loader: Any, gx_runner: Any, sink: Any, client: Any | None = None,
                 clock: Callable[[], datetime] = utcnow):
        self.settings = settings
        self.loader = loader
        self.gx = gx_runner
        self.sink = sink
        self.client = client            # None = dry run (no API calls)
        self.clock = clock

    def run_once(self) -> RunSummary:
        s = self.settings
        datasets = load_rules(s.rules_dir)
        git_commit = resolve_git_commit(s.rules_dir, s.git_commit)
        now = self.clock()
        run_id = new_run_id(now)
        summary = RunSummary(run_id=run_id, results=[])

        versions: dict[str, int] = {}
        if self.client is not None:
            summary.sync = self.client.sync_rules(sync_payload(datasets, git_commit))
            log.info("rules synced: %s", summary.sync)
            try:
                versions = self.client.rule_versions()
            except Exception as exc:  # noqa: BLE001
                log.info("rule versions unavailable (%s); sending ruleVersion null", exc)

        for ds in datasets:
            summary.results.extend(self._run_dataset(ds, now))
        for r in summary.results:
            r.rule_version = versions.get(r.rule.key)

        server_blocks: list[str] | None = None
        if self.client is not None:
            try:
                summary.response = self.client.post_check_runs(check_runs_payload(run_id, summary.results))
                summary.posted = True
                server_blocks = list(summary.response.get("blockPublication") or [])
            except Exception:
                log.exception("posting check runs failed; results are kept in Bronze with posted=false")
                summary.bronze_path = self._write_bronze(run_id, now, summary.results, git_commit, posted=False)
                self._apply_blocks(run_id, now, summary, local_block_list(summary.results))
                raise
        summary.bronze_path = self._write_bronze(run_id, now, summary.results, git_commit, summary.posted)
        self._apply_blocks(run_id, now, summary,
                           server_blocks if server_blocks is not None else local_block_list(summary.results))
        c = summary.counts()
        log.info("run %s: %d passed, %d failed, %d errors; blocked=%s", run_id, c["PASSED"], c["FAILED"],
                 c["ERROR"], summary.blocked)
        return summary

    def _run_dataset(self, ds: DatasetRules, now: datetime) -> list[CheckResult]:
        try:
            df = self.loader.source(ds.source)
        except Exception as exc:  # noqa: BLE001
            log.error("cannot read %s (%s): %s", ds.dataset, ds.source, exc)
            t = self.clock()
            return [error_result(r, f"source unavailable: {exc}", t, t) for r in ds.rules]
        refs: dict[str, Any] = {}

        def reference(table: str) -> Any:
            if table not in refs:
                refs[table] = self.loader.reference(table)
            return refs[table]

        return [evaluate_rule(r, ds, df, reference, self.gx, now, self.settings.sample_rows, self.clock)
                for r in ds.rules]

    def _write_bronze(self, run_id: str, now: datetime, results: list[CheckResult], git_commit: str,
                      posted: bool) -> str:
        lines = [r.to_bronze(run_id, self.settings.mode, git_commit, posted) for r in results]
        return self.sink.write_bronze(run_id, now, lines)

    def _apply_blocks(self, run_id: str, now: datetime, summary: RunSummary, blocked: list[str]) -> None:
        by_dataset: dict[str, list[CheckResult]] = {}
        for r in summary.results:
            if r.rule.blocks_publication:
                by_dataset.setdefault(r.rule.dataset, []).append(r)
        for dataset in sorted(set(blocked)):
            keys = [r.rule.key for r in by_dataset.get(dataset, []) if r.status == "FAILED"]
            self.sink.block(dataset, run_id, now, keys)
            summary.blocked.append(dataset)
        # Unblock only when every blocking rule of the dataset ran and passed in this batch.
        for dataset, results in by_dataset.items():
            if dataset in blocked:
                continue
            if all(r.status == "PASSED" for r in results) and self.sink.unblock(dataset):
                summary.unblocked.append(dataset)
