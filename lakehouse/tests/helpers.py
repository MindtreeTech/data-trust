import json
from datetime import datetime, timedelta

from datatrust_lakehouse.sparkutil import values_df

T0 = datetime(2026, 12, 28, 6, 0, 0)


def line(run="run-1", key="fin.a.b", dataset="gold.fact_vendor_spend", status="PASSED", dim="COMPLETENESS",
         sev="CRITICAL", failed=None, total=None, finished="2026-12-28T06:00:01.000Z", sample=None, version=1):
    return json.dumps({
        "runId": run, "ruleKey": key, "ruleVersion": version, "dataset": dataset,
        "startedAt": (datetime.fromisoformat(finished.replace("Z", "")) - timedelta(seconds=1.5)).isoformat() + "Z",
        "finishedAt": finished, "status": status,
        "observedValue": "1", "expectedValue": "0", "failedRowCount": failed, "totalRowCount": total,
        "resultText": "x", "maskedSample": sample or [], "ruleName": "Rule", "dimension": dim, "severity": sev,
        "expectationType": "expect_column_values_to_not_be_null", "blocksPublication": sev == "CRITICAL",
        "checkScore": 100.0, "gitPath": "quality-rules/fin/a.yml", "gitCommit": "abc", "engineMode": "local",
        "posted": True})


def lines_df(spark, lines, source="file:/lake/bronze/check_results/run_date=2026-12-28/run-1.jsonl"):
    return values_df(spark, [("value", "string"), ("source_file", "string")], [(l, source) for l in lines])


def bronze_df(spark, lines, ingested_at=T0):
    from datatrust_lakehouse.bronze import parse_check_results
    return parse_check_results(lines_df(spark, lines), ingested_at)


def datasets_df(spark, rows):
    """rows: (id, qualified_name, certification_status)"""
    return values_df(spark, [("id", "string"), ("qualified_name", "string"), ("certification_status", "string")], rows)
