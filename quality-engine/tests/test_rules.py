"""Rule loading and JSON Schema validation of quality-rules/."""
import shutil
from collections import Counter

import pytest
import yaml

from datatrust_quality.rules import RuleValidationError, load_rules, sync_payload

DIMENSIONS = {"COMPLETENESS", "ACCURACY", "TIMELINESS", "UNIQUENESS", "VALIDITY"}
SEVERITIES = {"CRITICAL", "MEDIUM", "LOW"}


def all_rules(datasets):
    return [r for ds in datasets for r in ds.rules]


def test_repository_rules_are_valid(datasets):
    assert len(datasets) >= 8
    rules = all_rules(datasets)
    assert {r.dimension for r in rules} == DIMENSIONS
    assert {r.severity for r in rules} == SEVERITIES
    assert len({r.key for r in rules}) == len(rules)


def test_scorecard_rules_exist(datasets):
    by_key = {r.key: r for r in all_rules(datasets)}
    ledger = by_key["fin.vendor_spend.total_matches_ledger"]
    assert (ledger.dataset, ledger.name, ledger.severity, ledger.expectation) == (
        "gold.fact_vendor_spend", "Total matches SAP ledger", "CRITICAL", "reconcile_sum")
    assert ledger.blocks_publication
    assert by_key["fin.sap_invoice_line.late_data_2h"].name == "Late data under 2 hours"
    assert by_key["proc.vendor.tax_id_unique"].name == "Tax ID is unique"
    assert by_key["proc.po_line.currency_valid"].severity == "MEDIUM"


def test_every_rule_has_valid_and_invalid_tests(datasets):
    missing = [r.key for r in all_rules(datasets) if not r.tests or set(r.tests) != {"valid", "invalid"}]
    assert missing == []


def test_only_critical_rules_block_publication(datasets):
    for r in all_rules(datasets):
        if r.blocks_publication:
            assert r.severity == "CRITICAL", r.key


def test_sync_payload_matches_contract(datasets):
    payload = sync_payload(datasets, "abc123")
    assert payload["gitCommit"] == "abc123"
    entry = payload["rules"][0]
    assert set(entry) == {"ruleKey", "dataset", "name", "dimension", "severity", "expectationType", "config",
                          "gitPath", "reviewedBy", "blocksPublication"}
    assert entry["gitPath"].startswith("quality-rules/")
    assert isinstance(entry["blocksPublication"], bool)
    assert len(payload["rules"]) == len(all_rules(datasets))
    assert all("tests" not in r["config"] for r in payload["rules"])


@pytest.fixture
def scratch_rules(tmp_path, rules_dir):
    shutil.copy(rules_dir / "schema.json", tmp_path / "schema.json")
    (tmp_path / "fin").mkdir()
    return tmp_path


GOOD = {
    "dataset": "gold.fact_vendor_spend",
    "source": {"type": "sql", "database": "estate", "table": "fin.fact_vendor_spend"},
    "owner_review": "f.owner",
    "rules": [{"key": "fin.vendor_spend.invoice_id_not_null", "name": "Invoice ID is filled",
               "dimension": "COMPLETENESS", "severity": "CRITICAL", "blocks_publication": True,
               "expectation": "expect_column_values_to_not_be_null", "kwargs": {"column": "invoice_id"}}],
}


def write(folder, name, doc):
    (folder / name).write_text(yaml.safe_dump(doc), encoding="utf-8")


def mutate(**rule_changes):
    import copy
    doc = copy.deepcopy(GOOD)
    for k, v in rule_changes.items():
        if v is None:
            doc["rules"][0].pop(k, None)
        else:
            doc["rules"][0][k] = v
    return doc


def test_good_file_loads(scratch_rules):
    write(scratch_rules / "fin", "a.yml", GOOD)
    (ds,) = load_rules(scratch_rules)
    assert ds.rules[0].git_path == "quality-rules/fin/a.yml"
    assert ds.rules[0].reviewed_by == "f.owner"


@pytest.mark.parametrize("doc, fragment", [
    (mutate(dimension="CORRECTNESS"), "dimension"),
    (mutate(severity="HIGH"), "severity"),
    (mutate(blocks_publication=None), "blocks_publication"),
    (mutate(severity="LOW", blocks_publication=True), "CRITICAL"),
    (mutate(expectation="expect_magic"), "expectation"),
    (mutate(key="Bad Key"), "key"),
    (mutate(kwargs={}), "column"),
    (mutate(expectation="reconcile_sum", kwargs={"column": "amount"}), "reference_table"),
    (mutate(expectation="freshness_within_hours", kwargs={"column": "loaded_at"}), "max_hours"),
    (mutate(name=None), "name"),
    ({**GOOD, "source": {"type": "file", "path": "../etc/passwd.csv"}}, "source"),
    ({**GOOD, "source": {"type": "sql", "database": "estate", "table": "fin.x; drop table y"}}, "source"),
    ({**GOOD, "dataset": "fact_vendor_spend"}, "dataset"),
    ({**GOOD, "unknown": 1}, "unknown"),
])
def test_invalid_files_are_rejected(scratch_rules, doc, fragment):
    write(scratch_rules / "fin", "a.yml", doc)
    with pytest.raises(RuleValidationError) as err:
        load_rules(scratch_rules)
    assert fragment in str(err.value)


def test_duplicate_rule_keys_rejected(scratch_rules):
    write(scratch_rules / "fin", "a.yml", GOOD)
    write(scratch_rules / "fin", "b.yml", {**GOOD, "dataset": "gold.other"})
    with pytest.raises(RuleValidationError, match="duplicate rule key"):
        load_rules(scratch_rules)


def test_duplicate_dataset_rejected(scratch_rules):
    write(scratch_rules / "fin", "a.yml", GOOD)
    write(scratch_rules / "fin", "b.yml", mutate(key="fin.vendor_spend.other"))
    with pytest.raises(RuleValidationError, match="already defined"):
        load_rules(scratch_rules)


def test_rule_key_must_match_domain_folder(scratch_rules):
    (scratch_rules / "proc").mkdir()
    write(scratch_rules / "proc", "a.yml", GOOD)
    with pytest.raises(RuleValidationError, match="domain folder"):
        load_rules(scratch_rules)


def test_yaml_syntax_error_reported(scratch_rules):
    (scratch_rules / "fin" / "a.yml").write_text("dataset: [unclosed", encoding="utf-8")
    with pytest.raises(RuleValidationError, match="YAML error"):
        load_rules(scratch_rules)


def test_rule_counts_by_dimension_and_severity(datasets):
    rules = all_rules(datasets)
    dims = Counter(r.dimension for r in rules)
    sevs = Counter(r.severity for r in rules)
    assert sum(dims.values()) == sum(sevs.values()) == len(rules)
    assert min(dims.values()) >= 3 and min(sevs.values()) >= 5
