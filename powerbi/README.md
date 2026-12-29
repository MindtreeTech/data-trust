# DataTrust data office report (Power BI)

Management reports for the data office (design section 6: "Gold … used for all reports"). The model reads only the
Gold layer of the metadata lakehouse (`<catalog>.gold.*` on Databricks SQL, or the Delta folders locally). Not
runnable locally; this file is the model specification.

## Connection

* Source: Databricks SQL warehouse, Unity Catalog `dt_<env>.gold` (Azure Databricks connector, Entra SSO / service
  principal for scheduled refresh). Import mode, daily refresh after `datatrust-lakehouse-<env>` (02:30 Sydney + 1 h).
* Row-level security: role per domain on `dim_domain[domain_code]` (mapped from Entra groups); data office leads see
  all. No personal data is in Gold (owners are names/teams only; samples never reach Gold).

## Star schema

```
                      dim_date (date_key)
                     /     |       |       \
 dim_rule ── fact_check_run   fact_dataset_score   fact_data_issue ── dim_owner
   (rule_key,                 \       |           /   (owner_person_id → owner_id)
    rule_version)              \      |          /
                                dim_dataset (dataset_id, is_current) ── dim_domain (domain_code)
                                      |
                              fact_certification
```

| Table | Grain / key | Relationships (many → one, single direction) |
|---|---|---|
| `fact_check_run` | one row per check execution | `date_key` → dim_date; `dataset_id` → dim_dataset; (`rule_key`,`rule_version`) → dim_rule (use `rule_sk` = xxhash64 of both) |
| `fact_dataset_score` | one row per dataset per day | `date_key` → dim_date; `dataset_id` → dim_dataset |
| `fact_data_issue` | one row per issue | `created_date_key` → dim_date (active), `resolved_date_key` → dim_date (inactive, USERELATIONSHIP); `dataset_id` → dim_dataset; `owner_person_id` → dim_owner |
| `fact_certification` | one row per certification event | `date_key` → dim_date; `dataset_id` → dim_dataset |
| `dim_dataset` | SCD2 (`dataset_sk`); model filters `is_current = TRUE` for slicing, history table kept for "as was" pages | `domain_code` → dim_domain |
| `dim_rule`, `dim_owner`, `dim_domain`, `dim_date` | conformed dimensions | `dim_date` marked as date table |
| `platform_checks` | one row per platform check per lakehouse run | disconnected (Platform health page) |

Note: for "as was" reporting join facts to `dim_dataset` on `dataset_id` and `date` between `valid_from` and
`coalesce(valid_to, today)` in a SQL view (`gold.v_fact_dataset_score_asof`) rather than in DAX.

## DAX measures

```dax
-- Weights as in the platform (CONTRACT section 6); keep in step with dt.quality.weights.*
Overall Score =
VAR LatestDay = MAX ( fact_dataset_score[score_date] )
RETURN
    AVERAGEX (
        FILTER ( fact_dataset_score, fact_dataset_score[score_date] = LatestDay ),
        fact_dataset_score[overall]
    )

Overall Score (period avg) = AVERAGE ( fact_dataset_score[overall] )

Score 30d =
CALCULATE (
    AVERAGE ( fact_dataset_score[overall] ),
    DATESINPERIOD ( dim_date[date], MAX ( dim_date[date] ), -30, DAY )
)

Score vs Target = [Overall Score] - AVERAGE ( dim_domain[score_target] )

Certified % =
DIVIDE (
    CALCULATE ( COUNTROWS ( dim_dataset ), dim_dataset[is_current] = TRUE (), dim_dataset[certification_status] = "CERTIFIED" ),
    CALCULATE ( COUNTROWS ( dim_dataset ), dim_dataset[is_current] = TRUE () )
)

Certified % change 90d =
VAR Now = [Certified %]
VAR Then90 =
    CALCULATE (
        DIVIDE (
            COUNTROWS ( FILTER ( dim_dataset, dim_dataset[certification_status] = "CERTIFIED" ) ),
            COUNTROWS ( dim_dataset )
        ),
        FILTER (
            ALL ( dim_dataset ),
            dim_dataset[valid_from] <= TODAY () - 90
                && ( ISBLANK ( dim_dataset[valid_to] ) || dim_dataset[valid_to] > TODAY () - 90 )
        )
    )
RETURN ( Now - Then90 ) * 100

Checks Run = COUNTROWS ( fact_check_run )

Checks Pass Rate =
DIVIDE ( CALCULATE ( COUNTROWS ( fact_check_run ), fact_check_run[status] = "PASSED" ), [Checks Run] )

Critical Failures =
CALCULATE ( COUNTROWS ( fact_check_run ), fact_check_run[status] = "FAILED", fact_check_run[severity] = "CRITICAL" )

Open Issues = CALCULATE ( COUNTROWS ( fact_data_issue ), fact_data_issue[is_open] = TRUE () )

Issues Past SLA =
CALCULATE ( COUNTROWS ( fact_data_issue ), fact_data_issue[is_open] = TRUE (), fact_data_issue[past_sla] = TRUE () )

Issues Resolved Past SLA =
CALCULATE ( COUNTROWS ( fact_data_issue ), fact_data_issue[is_open] = FALSE (), fact_data_issue[past_sla] = TRUE () )

Mean Resolution Hours =
CALCULATE (
    AVERAGE ( fact_data_issue[resolution_hours] ),
    fact_data_issue[is_open] = FALSE (),
    USERELATIONSHIP ( fact_data_issue[resolved_date_key], dim_date[date_key] )
)

Certifications Suspended =
CALCULATE ( COUNTROWS ( fact_certification ), fact_certification[event] = "SUSPENDED" )

Platform Checks Failing =
VAR LastRun = MAX ( platform_checks[checked_at] )
RETURN CALCULATE ( COUNTROWS ( platform_checks ), platform_checks[checked_at] = LastRun, platform_checks[status] = "FAILED" )
```

Dimension scores: `Completeness Score = AVERAGE ( fact_dataset_score[completeness] )` (same for accuracy,
timeliness, uniqueness, validity; BLANK when a dataset has no checks in that dimension, matching the API).

## Pages

1. **Data office overview** — cards: Overall Score vs target, Certified % (+ change 90d), Checks Run / Pass Rate,
   Critical Failures, Issues Past SLA; score trend by month with target line; score by domain.
2. **Domain scorecard** — mirrors portal Screen 2: trend, score by dimension (bar), failing checks table
   (`fact_check_run` latest FAILED per rule: dataset, check, result, severity, owner).
3. **Issues and SLA** — open issues by severity and age, past-SLA list, Mean Resolution Hours by severity and month,
   issues by root-cause origin (CHECK vs MANUAL).
4. **Certification** — certified datasets over time (SCD2), suspensions/restorations (`fact_certification`),
   datasets nearing expiry.
5. **Rule coverage** — active rules by dimension/severity per domain (`dim_rule`), datasets without critical rules,
   most-failing rules (alert-fatigue tuning).
6. **Platform health** — `platform_checks` latest status and history (coverage, freshness, consistency).
