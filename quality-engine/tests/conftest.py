import os
from pathlib import Path

import pytest

os.environ.setdefault("GX_ANALYTICS_ENABLED", "False")

REPO = Path(__file__).resolve().parents[2]
RULES_DIR = REPO / "quality-rules"


@pytest.fixture(scope="session")
def rules_dir() -> Path:
    return RULES_DIR


@pytest.fixture(scope="session")
def datasets(rules_dir):
    from datatrust_quality.rules import load_rules
    return load_rules(rules_dir)


@pytest.fixture(scope="session")
def gx_runner():
    from datatrust_quality.gx_runner import GxRunner
    return GxRunner("pandas")


def make_rule(expectation, kwargs, **over):
    from datatrust_quality.rules import Rule
    base = dict(key="fin.test.rule", name="Test rule", dimension="VALIDITY", severity="MEDIUM",
                expectation=expectation, kwargs=kwargs, dataset="gold.test", git_path="quality-rules/fin/test.yml",
                reviewed_by="f.owner")
    base.update(over)
    return Rule(**base)


def make_ds(rules=(), **over):
    from datatrust_quality.rules import DatasetRules
    base = dict(dataset="gold.test", source={"type": "sql", "database": "estate", "table": "fin.test"},
                owner_review="f.owner", git_path="quality-rules/fin/test.yml", rules=tuple(rules))
    base.update(over)
    return DatasetRules(**base)
