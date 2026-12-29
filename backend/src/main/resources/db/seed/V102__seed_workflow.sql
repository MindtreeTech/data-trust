-- Synthetic seed (dev/local only): issues DQ-1019..DQ-1042 (screen 4), approvals (screen 5), certification history,
-- integration messages, and the dev seed clock used by DevSeedAdjuster.

CREATE TABLE dt.dev_seed_anchor (anchor_at DATETIME2(3) NOT NULL);
INSERT INTO dt.dev_seed_anchor (anchor_at) VALUES (SYSUTCDATETIME());

-- entity ISSUE / APPROVAL; sla_offset_minutes = business minutes from "now" to the SLA due time for open issues
-- (negative = already past), applied at every startup so e.g. DQ-1042 always reads "Past by 3 h".
CREATE TABLE dt.dev_seed_clock (
    entity VARCHAR(20) NOT NULL, entity_id VARCHAR(40) NOT NULL, sla_offset_minutes INT NULL,
    CONSTRAINT pk_dev_seed_clock PRIMARY KEY (entity, entity_id));

DECLARE @iss TABLE (id VARCHAR(20), title NVARCHAR(300), descr NVARCHAR(2000), qn VARCHAR(256), sev VARCHAR(10),
    status VARCHAR(20), assignee VARCHAR(40), origin VARCHAR(10), rule_key VARCHAR(200), sla_offset INT,
    age_hours INT, resolved_hours_ago INT, root_cause NVARCHAR(2000), sn_ref VARCHAR(40));

INSERT INTO @iss VALUES
 -- Screen 4 (Finance, open)
 ('DQ-1042', N'Spend total differs from ledger', N'Daily reconciliation of gold.fact_vendor_spend to the SAP ledger is outside tolerance (0.34% vs 0.10%).', 'gold.fact_vendor_spend', 'CRITICAL', 'INVESTIGATING', 'p-engineer', 'CHECK', 'fin.vendor_spend.total_matches_ledger', -180, 7, NULL, NULL, 'INC0041042'),
 ('DQ-1039', N'Duplicate vendor tax IDs', N'14 vendors share a tax ID with another vendor record.', 'gold.dim_vendor', 'CRITICAL', 'ASSIGNED', 'p-owner', 'CHECK', 'proc.vendor.tax_id_unique', -300, 9, NULL, NULL, 'INC0041039'),
 ('DQ-1037', N'Invoice feed late', N'The Oracle invoice feed arrived 3 h 12 min after the batch window.', 'silver.invoice_line', 'CRITICAL', 'FIX_IN_TEST', 'p-engineer', 'CHECK', 'fin.invoice_line.late_data_under_2_hours', 120, 2, NULL, NULL, 'INC0041037'),
 ('DQ-1031', N'Invalid currency codes', N'22 SAP invoice lines carry currency codes outside ISO 4217.', 'silver.sap_invoice_line', 'MEDIUM', 'ASSIGNED', 'p-owner', 'CHECK', 'fin.sap_invoice_line.currency_valid', 960, 10, NULL, NULL, NULL),
 ('DQ-1028', N'Missing cost centre names', N'New cost centres were created in SAP without names.', 'gold.dim_cost_centre', 'MEDIUM', 'ASSIGNED', 'p-engineer', 'CHECK', 'fin.cost_centre.name_filled', 1200, 3, NULL, NULL, NULL),
 ('DQ-1024', N'Old values in supplier region', N'Supplier region still uses the retired ANZ value for some vendors; the source team is updating MDM.', 'gold.dim_vendor', 'LOW', 'WAITING_ON_SOURCE', 'p-owner', 'MANUAL', NULL, 2400, 30, NULL, NULL, NULL),
 ('DQ-1019', N'Unclear column descriptions', N'Several report columns have no description, so analysts are unsure what spend_amount includes.', 'report.spend_monthly', 'LOW', 'OPEN', NULL, 'MANUAL', NULL, 4320, 8, NULL, NULL, NULL),
 -- Finance history
 ('DQ-1020', N'Duplicate invoice lines after reload', N'A rerun loaded the same invoice batch twice.', 'gold.fact_vendor_spend', 'CRITICAL', 'CLOSED', 'p-engineer', 'CHECK', 'fin.vendor_spend.invoice_line_unique', NULL, 1100, 1090, N'The reload job ran twice; the load is now an idempotent MERGE.', 'INC0040871'),
 ('DQ-1022', N'GL balance mismatch', N'GL balances did not reconcile after period close.', 'gold.fact_gl_balance', 'CRITICAL', 'RESOLVED', 'p-engineer', 'CHECK', 'fin.fact_gl_balance.total_matches_source', NULL, 900, 896, N'Late journal postings after close; reconciliation now waits for the close flag.', 'INC0040902'),
 ('DQ-1026', N'Late budget file', N'The budget upload arrived two days late.', 'gold.fact_budget', 'MEDIUM', 'RESOLVED', 'p-owner', 'CHECK', 'fin.fact_budget.loaded_on_time', NULL, 700, 650, N'FP&A missed the upload; reminder added.', NULL),
 ('DQ-1030', N'Exchange rates missing for public holiday', N'No rates were published on a public holiday.', 'silver.exchange_rate', 'MEDIUM', 'CLOSED', 'p-engineer', 'CHECK', 'fin.exchange_rate.key_not_null', NULL, 500, 480, N'Carry forward the previous business day rate.', NULL),
 ('DQ-1033', N'Typos in cost centre descriptions', NULL, 'gold.dim_cost_centre', 'LOW', 'RESOLVED', 'p-owner', 'MANUAL', NULL, NULL, 400, 300, NULL, NULL),
 -- Procurement
 ('DQ-1036', N'Vendor IDs missing in onboarding files', N'312 rows in the latest onboarding file have no vendor ID.', 'bronze.vendor_files', 'CRITICAL', 'INVESTIGATING', 'p-owner2', 'CHECK', 'proc.vendor_files.vendor_id_present', -60, 5, NULL, NULL, 'INC0041036'),
 ('DQ-1034', N'PO lines with invalid unit of measure', NULL, 'silver.oracle_po_line', 'MEDIUM', 'ASSIGNED', 'p-owner2', 'CHECK', 'proc.oracle_po_line.values_valid', 800, 12, NULL, NULL, NULL),
 ('DQ-1029', N'Goods receipts arriving late', NULL, 'silver.po_receipt', 'MEDIUM', 'ASSIGNED', 'p-engineer', 'CHECK', 'proc.po_receipt.loaded_on_time', 300, 20, NULL, NULL, NULL),
 ('DQ-1025', N'Contract end dates before start dates', NULL, 'silver.contract', 'LOW', 'OPEN', NULL, 'MANUAL', NULL, 3000, 40, NULL, NULL, NULL),
 ('DQ-1040', N'Category mapping gaps', N'Some spend lines map to the "Unclassified" category.', 'gold.dim_category', 'LOW', 'OPEN', NULL, 'MANUAL', NULL, 4500, 4, NULL, NULL, NULL),
 -- Customer
 ('DQ-1041', N'Customer contacts with invalid email format', NULL, 'silver.customer_contact', 'MEDIUM', 'INVESTIGATING', 'p-cust', 'CHECK', 'cust.customer_contact.values_valid', 700, 6, NULL, NULL, NULL),
 ('DQ-1038', N'CRM event stream gaps', NULL, 'bronze.crm_events', 'MEDIUM', 'ASSIGNED', 'p-engineer', 'CHECK', 'cust.crm_events.values_valid', 200, 18, NULL, NULL, NULL),
 ('DQ-1032', N'Web sessions missing customer key', NULL, 'silver.web_session', 'LOW', 'OPEN', NULL, 'MANUAL', NULL, 2000, 60, NULL, NULL, NULL),
 ('DQ-1023', N'Duplicate customers after CRM merge', NULL, 'gold.dim_customer', 'MEDIUM', 'RESOLVED', 'p-cust', 'CHECK', 'cust.dim_customer.key_unique', NULL, 850, 800, N'Merge rule fixed in MDM.', NULL),
 -- People
 ('DQ-1035', N'Payroll run totals differ from finance', NULL, 'silver.payroll_run', 'CRITICAL', 'RESOLVED', 'p-ppl', 'CHECK', 'ppl.payroll_run.values_valid', NULL, 300, 294, N'A late adjustment run was missing from the extract.', 'INC0041012'),
 ('DQ-1027', N'Negative leave balances', NULL, 'silver.leave_balance', 'MEDIUM', 'ASSIGNED', 'p-ppl', 'CHECK', 'ppl.leave_balance.values_valid', 1100, 7, NULL, NULL, NULL),
 ('DQ-1021', N'Department names out of date', NULL, 'gold.dim_employee', 'LOW', 'CLOSED', 'p-ppl', 'MANUAL', NULL, NULL, 1000, 900, NULL, NULL);

INSERT INTO dt.data_issue (id, title, description, dataset_id, severity, status, owner_person_id, assignee_person_id,
    created_by, created_at, updated_at, sla_due_at, resolved_at, root_cause, origin, rule_key, servicenow_ref)
SELECT i.id, i.title, i.descr, d.id, i.sev, i.status, d.owner_person_id, i.assignee,
       CASE i.origin WHEN 'CHECK' THEN 'p-pipeline' ELSE 'p-consumer' END,
       DATEADD(hour, -i.age_hours, SYSUTCDATETIME()),
       COALESCE(DATEADD(hour, -i.resolved_hours_ago, SYSUTCDATETIME()), DATEADD(hour, -1, SYSUTCDATETIME())),
       CASE WHEN i.sla_offset IS NOT NULL THEN DATEADD(minute, i.sla_offset, SYSUTCDATETIME())
            ELSE DATEADD(hour, CASE i.sev WHEN 'CRITICAL' THEN 4 WHEN 'MEDIUM' THEN 72 ELSE 240 END - i.age_hours, SYSUTCDATETIME()) END,
       CASE WHEN i.resolved_hours_ago IS NULL THEN NULL ELSE DATEADD(hour, -i.resolved_hours_ago, SYSUTCDATETIME()) END,
       i.root_cause, i.origin, i.rule_key, i.sn_ref
FROM @iss i JOIN dt.dataset_profile d ON d.qualified_name = i.qn;

INSERT INTO dt.issue_event (issue_id, at, actor, from_status, to_status, note)
SELECT i.id, DATEADD(hour, -i.age_hours, SYSUTCDATETIME()), CASE i.origin WHEN 'CHECK' THEN 'p-pipeline' ELSE 'p-consumer' END,
       NULL, CASE WHEN i.sev = 'LOW' THEN 'OPEN' ELSE 'ASSIGNED' END, CONCAT(N'Created (', LOWER(i.origin), N')')
FROM @iss i;

INSERT INTO dt.issue_event (issue_id, at, actor, from_status, to_status, note)
SELECT i.id, DATEADD(minute, -(i.age_hours * 30), SYSUTCDATETIME()), COALESCE(i.assignee, 'p-steward'),
       CASE WHEN i.sev = 'LOW' THEN 'OPEN' ELSE 'ASSIGNED' END, i.status,
       CASE i.status WHEN 'INVESTIGATING' THEN N'Looking into it with the source team'
                     WHEN 'FIX_IN_TEST' THEN N'Fix deployed to test; monitoring the next load'
                     WHEN 'WAITING_ON_SOURCE' THEN N'Waiting for the MDM team to update source values'
                     ELSE COALESCE(i.root_cause, N'Resolved') END
FROM @iss i WHERE i.status NOT IN ('OPEN', 'ASSIGNED');

INSERT INTO dt.dev_seed_clock (entity, entity_id, sla_offset_minutes) SELECT 'ISSUE', id, sla_offset FROM @iss;

ALTER SEQUENCE dt.issue_seq RESTART WITH 1043;

-- Approvals (screen 5) plus two decided ones.
DECLARE @apr TABLE (id VARCHAR(20), rtype VARCHAR(20), qn VARCHAR(256), requester VARCHAR(40), age_min INT,
    summary NVARCHAR(300), justification NVARCHAR(2000), detail NVARCHAR(MAX), risk VARCHAR(10), status VARCHAR(20),
    approver VARCHAR(40), decided_min_ago INT, reason NVARCHAR(2000));
INSERT INTO @apr VALUES
 ('AR-1001', 'ACCESS', 'gold.dim_vendor', 'p-consumer', 125, N'analyst role', N'Vendor analysis for the quarterly spend review.', N'{"role":"analyst"}', 'LOW', 'PENDING', NULL, NULL, NULL),
 ('AR-1002', 'CERTIFICATION', 'silver.sap_invoice_line', 'p-engineer', 1560, N'certify dataset', N'All critical checks have run for 30 days and the owner has reviewed the rules.', N'{"level":"Certified"}', 'MEDIUM', 'PENDING', NULL, NULL, NULL),
 ('AR-1003', 'SCHEMA_CHANGE', 'gold.fact_contract_sla', 'p-engineer', 2900, N'remove column', N'sla_band is replaced by on_time_pct and is no longer maintained.', N'{"change":"Remove sla_band","column":"sla_band","downstreamAssets":6,"ownersNotified":"4 of 6","tests":"Passed","plannedRelease":"2026-11-18","rollback":"Restore Delta version"}', 'HIGH', 'PENDING', NULL, NULL, NULL),
 ('AR-1004', 'ACCESS', 'report.spend_monthly', 'p-manager', 4400, N'export role', N'Monthly board pack needs an Excel export.', N'{"role":"export"}', 'MEDIUM', 'PENDING', NULL, NULL, NULL),
 ('AR-1005', 'ACCESS', 'gold.fact_purchase_order', 'p-consumer', 20000, N'analyst role', N'Supplier spend analysis.', N'{"role":"analyst"}', 'LOW', 'APPROVED', 'p-owner2', 19000, N'Approved for the review period.'),
 ('AR-1006', 'CERTIFICATION', 'gold.dim_category', 'p-engineer', 60000, N'certify dataset', N'Ready for certification.', N'{"level":"Certified"}', 'MEDIUM', 'APPROVED', 'p-owner2', 57600, N'All certification checks met.');

INSERT INTO dt.approval_request (id, request_type, dataset_id, requested_by, requested_at, summary, justification,
    detail_json, risk, status, approver_person_id, decided_at, decision_reason)
SELECT a.id, a.rtype, d.id, a.requester, DATEADD(minute, -a.age_min, SYSUTCDATETIME()), a.summary, a.justification,
       a.detail, a.risk, a.status, a.approver,
       CASE WHEN a.decided_min_ago IS NULL THEN NULL ELSE DATEADD(minute, -a.decided_min_ago, SYSUTCDATETIME()) END,
       a.reason
FROM @apr a JOIN dt.dataset_profile d ON d.qualified_name = a.qn;

INSERT INTO dt.approval_event (approval_id, at, actor, from_status, to_status, note)
SELECT a.id, DATEADD(minute, -a.age_min, SYSUTCDATETIME()), a.requester, NULL, 'PENDING', a.justification FROM @apr a;
INSERT INTO dt.approval_event (approval_id, at, actor, from_status, to_status, note)
SELECT a.id, DATEADD(minute, -a.decided_min_ago, SYSUTCDATETIME()), a.approver, 'PENDING', a.status, a.reason
FROM @apr a WHERE a.approver IS NOT NULL;

INSERT INTO dt.dev_seed_clock (entity, entity_id, sla_offset_minutes) SELECT 'APPROVAL', id, NULL FROM @apr;

ALTER SEQUENCE dt.approval_seq RESTART WITH 1007;

-- Certification history: one CERTIFIED event per certified dataset at its certification time.
INSERT INTO dt.certification_event (dataset_id, at, event, actor, reason, score_30d)
SELECT d.id, d.certified_at, 'CERTIFIED', d.owner_person_id, N'Owner sign-off', s.score
FROM dt.dataset_profile d JOIN dt.dev_seed_dataset s ON s.qualified_name = d.qualified_name
WHERE d.certification_status = 'CERTIFIED';

-- Integration messages and events behind the open critical issues (Admin screen).
INSERT INTO dt.integration_message (channel, subject, payload_json, status, external_ref, created_at)
SELECT 'SERVICENOW', CONCAT(N'[DataTrust] ', i.id, N' ', i.title),
       CONCAT(N'{"short_description":"[DataTrust] ', i.id, N' ', i.title, N'","urgency":"1","impact":"1","category":"Data quality","correlation_id":"', i.id, N'","u_dataset":"', i.qn, N'"}'),
       'LOGGED', i.sn_ref, DATEADD(hour, -i.age_hours, SYSUTCDATETIME())
FROM @iss i WHERE i.sn_ref IS NOT NULL AND i.status NOT IN ('RESOLVED', 'CLOSED');

INSERT INTO dt.integration_message (channel, subject, payload_json, status, external_ref, created_at)
SELECT 'TEAMS', CONCAT(N'Critical data quality failure: ', i.qn),
       CONCAT(N'{"@type":"MessageCard","title":"Critical data quality failure: ', i.qn, N'","text":"', i.title, N'. Issue ', i.id, N'."}'),
       'LOGGED', NULL, DATEADD(hour, -i.age_hours, SYSUTCDATETIME())
FROM @iss i WHERE i.sev = 'CRITICAL' AND i.status NOT IN ('RESOLVED', 'CLOSED');

INSERT INTO dt.outbox_event (id, type, subject, data_json, created_at, status, sent_at)
SELECT LOWER(CONVERT(VARCHAR(36), NEWID())), 'DataTrust.Quality.CheckFailed', CONCAT('/datasets/', i.qn),
       CONCAT(N'{"dataset":"', i.qn, N'","ruleKey":"', i.rule_key, N'","issueId":"', i.id, N'","severity":"CRITICAL"}'),
       DATEADD(hour, -i.age_hours, SYSUTCDATETIME()), 'SENT', DATEADD(hour, -i.age_hours, SYSUTCDATETIME())
FROM @iss i WHERE i.sev = 'CRITICAL' AND i.status NOT IN ('RESOLVED', 'CLOSED');
