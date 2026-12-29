"""Load and validate rules-as-code (quality-rules/<domain>/<dataset>.yml) and build the /rules/sync payload."""
from __future__ import annotations

import json
import os
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import jsonschema
import yaml

CUSTOM_CHECKS = ("reconcile_sum", "freshness_within_hours", "row_count_matches_source")


class RuleValidationError(ValueError):
    """One or more rule files do not match quality-rules/schema.json (or break cross-file rules)."""

    def __init__(self, errors: list[str]):
        super().__init__("invalid quality rules:\n  " + "\n  ".join(errors))
        self.errors = errors


@dataclass(frozen=True)
class Rule:
    key: str
    name: str
    dimension: str
    severity: str
    expectation: str
    kwargs: dict[str, Any]
    dataset: str
    git_path: str
    reviewed_by: str
    blocks_publication: bool = False
    description: str = ""
    tests: dict[str, Any] | None = None

    @property
    def is_custom(self) -> bool:
        return self.expectation in CUSTOM_CHECKS

    def sync_entry(self) -> dict[str, Any]:
        """One rule of POST /rules/sync (CONTRACT section 6)."""
        return {
            "ruleKey": self.key,
            "dataset": self.dataset,
            "name": self.name,
            "dimension": self.dimension,
            "severity": self.severity,
            "expectationType": self.expectation,
            "config": dict(self.kwargs),
            "gitPath": self.git_path,
            "reviewedBy": self.reviewed_by,
            "blocksPublication": self.blocks_publication,
        }


@dataclass(frozen=True)
class DatasetRules:
    dataset: str
    source: dict[str, Any]
    owner_review: str
    git_path: str
    rules: tuple[Rule, ...]
    mask_columns: tuple[str, ...] = ()
    hash_columns: tuple[str, ...] = ()
    description: str = ""
    extra: dict[str, Any] = field(default_factory=dict)


def load_schema(rules_dir: str | os.PathLike) -> dict:
    with open(Path(rules_dir) / "schema.json", encoding="utf-8") as fh:
        return json.load(fh)


def rule_files(rules_dir: str | os.PathLike) -> list[Path]:
    root = Path(rules_dir)
    return sorted(p for p in root.rglob("*.y*ml") if p.suffix in (".yml", ".yaml"))


def _git_path(path: Path, rules_dir: Path) -> str:
    rel = path.resolve().relative_to(rules_dir.resolve()).as_posix()
    return f"quality-rules/{rel}"


def parse_dataset_file(doc: dict, git_path: str) -> DatasetRules:
    rules = tuple(
        Rule(
            key=r["key"], name=r["name"], dimension=r["dimension"], severity=r["severity"],
            expectation=r["expectation"], kwargs=dict(r.get("kwargs") or {}), dataset=doc["dataset"],
            git_path=git_path, reviewed_by=doc["owner_review"],
            blocks_publication=bool(r.get("blocks_publication", False)),
            description=r.get("description", ""), tests=r.get("tests"),
        )
        for r in doc["rules"]
    )
    return DatasetRules(
        dataset=doc["dataset"], source=dict(doc["source"]), owner_review=doc["owner_review"], git_path=git_path,
        rules=rules, mask_columns=tuple(doc.get("mask_columns") or ()), hash_columns=tuple(doc.get("hash_columns") or ()),
        description=doc.get("description", ""),
    )


def load_rules(rules_dir: str | os.PathLike) -> list[DatasetRules]:
    """Load every rule file, validating it against schema.json. Raises RuleValidationError listing all problems."""
    root = Path(rules_dir)
    validator = jsonschema.Draft202012Validator(load_schema(root))
    errors: list[str] = []
    loaded: list[DatasetRules] = []
    files = rule_files(root)
    if not files:
        raise RuleValidationError([f"no rule files under {root}"])
    for path in files:
        git_path = _git_path(path, root)
        try:
            with open(path, encoding="utf-8") as fh:
                doc = yaml.safe_load(fh)
        except yaml.YAMLError as exc:
            errors.append(f"{git_path}: YAML error: {exc}")
            continue
        file_errors = [f"{git_path}: {'/'.join(map(str, e.absolute_path)) or '<root>'}: {e.message}"
                       for e in sorted(validator.iter_errors(doc), key=lambda e: list(e.absolute_path))]
        if file_errors:
            errors.extend(file_errors)
            continue
        domain_folder = path.parent.name
        if path.parent.resolve() != root.resolve():
            for r in doc["rules"]:
                if not r["key"].startswith(domain_folder + "."):
                    errors.append(f"{git_path}: rule key {r['key']} must start with the domain folder '{domain_folder}.'")
        loaded.append(parse_dataset_file(doc, git_path))
    seen_keys: dict[str, str] = {}
    seen_datasets: dict[str, str] = {}
    for ds in loaded:
        if ds.dataset in seen_datasets:
            errors.append(f"{ds.git_path}: dataset {ds.dataset} is already defined in {seen_datasets[ds.dataset]}")
        seen_datasets[ds.dataset] = ds.git_path
        for r in ds.rules:
            if r.key in seen_keys:
                errors.append(f"{ds.git_path}: duplicate rule key {r.key} (also in {seen_keys[r.key]})")
            seen_keys[r.key] = ds.git_path
    if errors:
        raise RuleValidationError(errors)
    return loaded


def resolve_git_commit(rules_dir: str | os.PathLike, configured: str = "") -> str:
    if configured:
        return configured
    try:
        out = subprocess.run(["git", "rev-parse", "--short=12", "HEAD"], cwd=rules_dir, capture_output=True,
                             text=True, timeout=10, check=True)
        return out.stdout.strip() or "local"
    except (OSError, subprocess.SubprocessError):
        return "local"


def sync_payload(datasets: list[DatasetRules], git_commit: str) -> dict[str, Any]:
    return {"gitCommit": git_commit, "rules": [r.sync_entry() for ds in datasets for r in ds.rules]}
