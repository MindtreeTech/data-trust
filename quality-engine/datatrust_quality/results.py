"""Check results: the POST /check-runs payload (CONTRACT section 6) and the Bronze JSON line (section 7)."""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any

from .rules import Rule

STATUSES = ("PASSED", "FAILED", "ERROR")
API_RESULT_KEYS = ("ruleKey", "ruleVersion", "dataset", "startedAt", "finishedAt", "status", "observedValue",
                   "expectedValue", "failedRowCount", "totalRowCount", "resultText", "maskedSample")


def iso(ts: datetime) -> str:
    if ts.tzinfo is None:
        ts = ts.replace(tzinfo=timezone.utc)
    return ts.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def check_score(status: str, failed: int | None, total: int | None) -> float:
    """CONTRACT section 6 'Scoring': 100 if PASSED; FAILED with row counts -> max(0, 100*(1-failed/total)); else 0."""
    if status == "PASSED":
        return 100.0
    if status == "FAILED" and failed is not None and total:
        return max(0.0, 100.0 * (1.0 - failed / total))
    return 0.0


@dataclass
class Outcome:
    """What a check produced, before it is tied to a rule and a run."""
    success: bool
    observed: Any = None
    expected: Any = None
    failed_rows: int | None = None
    total_rows: int | None = None
    text: str = ""
    sample: list[dict] = field(default_factory=list)


@dataclass
class CheckResult:
    rule: Rule
    status: str
    started_at: datetime
    finished_at: datetime
    observed_value: str | None = None
    expected_value: str | None = None
    failed_row_count: int | None = None
    total_row_count: int | None = None
    result_text: str = ""
    masked_sample: list[dict] = field(default_factory=list)
    rule_version: int | None = None

    def __post_init__(self):
        if self.status not in STATUSES:
            raise ValueError(f"bad status {self.status}")

    @property
    def score(self) -> float:
        return check_score(self.status, self.failed_row_count, self.total_row_count)

    def to_api(self) -> dict[str, Any]:
        return {
            "ruleKey": self.rule.key,
            "ruleVersion": self.rule_version,
            "dataset": self.rule.dataset,
            "startedAt": iso(self.started_at),
            "finishedAt": iso(self.finished_at),
            "status": self.status,
            "observedValue": self.observed_value,
            "expectedValue": self.expected_value,
            "failedRowCount": self.failed_row_count,
            "totalRowCount": self.total_row_count,
            "resultText": self.result_text,
            "maskedSample": self.masked_sample if self.status == "FAILED" else [],
        }

    def to_bronze(self, run_id: str, engine_mode: str, git_commit: str, posted: bool) -> dict[str, Any]:
        line = {"runId": run_id, **self.to_api()}
        line.update({
            "ruleName": self.rule.name,
            "dimension": self.rule.dimension,
            "severity": self.rule.severity,
            "expectationType": self.rule.expectation,
            "blocksPublication": self.rule.blocks_publication,
            "checkScore": round(self.score, 4),
            "gitPath": self.rule.git_path,
            "gitCommit": git_commit,
            "engineMode": engine_mode,
            "posted": posted,
        })
        return line


def from_outcome(rule: Rule, outcome: Outcome, started: datetime, finished: datetime) -> CheckResult:
    return CheckResult(
        rule=rule, status="PASSED" if outcome.success else "FAILED", started_at=started, finished_at=finished,
        observed_value=_text(outcome.observed), expected_value=_text(outcome.expected),
        failed_row_count=outcome.failed_rows, total_row_count=outcome.total_rows, result_text=outcome.text,
        masked_sample=outcome.sample if not outcome.success else [],
    )


def error_result(rule: Rule, exc: BaseException | str, started: datetime, finished: datetime) -> CheckResult:
    msg = exc if isinstance(exc, str) else f"{type(exc).__name__}: {exc}"
    return CheckResult(rule=rule, status="ERROR", started_at=started, finished_at=finished,
                       result_text=("Check error: " + msg)[:1000])


def _text(value: Any) -> str | None:
    if value is None:
        return None
    if isinstance(value, float):
        return f"{value:.4f}".rstrip("0").rstrip(".")
    if isinstance(value, (list, tuple, set)):
        return ", ".join(map(str, value))[:400]
    return str(value)[:400]


def check_runs_payload(run_id: str, results: list[CheckResult]) -> dict[str, Any]:
    return {"runId": run_id, "results": [r.to_api() for r in results]}


def local_block_list(results: list[CheckResult]) -> list[str]:
    """Datasets with a FAILED blocks_publication rule (the backend computes the same list in its response)."""
    return sorted({r.rule.dataset for r in results if r.status == "FAILED" and r.rule.blocks_publication})
