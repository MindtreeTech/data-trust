// Contract-shaped mock of the DataTrust API (docs/CONTRACT.md section 6) for UI development without the backend.
// Usage: npm run mock-api   (listens on http://localhost:8090; `npm run start:mock` proxies /api to it)
// Synthetic data only, matching the design mock-ups. Tokens are opaque strings: this mock does no real authentication,
// but it applies the persona's roles and domains the way the backend does so screens can be tried per role.
import { createServer } from 'node:http';

const PORT = Number(process.env.PORT ?? 8090);
const HOUR = 3600_000;
const DAY = 24 * HOUR;
const now = () => Date.now();
const iso = (t) => new Date(t).toISOString();

// ---------------------------------------------------------------- people and personas (CONTRACT.md section 4)
const PEOPLE = {
  'p-consumer': { id: 'p-consumer', name: 'L. Analyst', team: 'Finance Analytics' },
  'p-owner': { id: 'p-owner', name: 'F. Owner', team: 'Finance Data' },
  'p-owner2': { id: 'p-owner2', name: 'P. Owner', team: 'Procurement' },
  'p-steward': { id: 'p-steward', name: 'S. Steward', team: 'Data Office' },
  'p-engineer': { id: 'p-engineer', name: 'D. Engineer', team: 'Data Engineering' },
  'p-admin': { id: 'p-admin', name: 'Platform Admin', team: 'Platform' },
  'p-manager': { id: 'p-manager', name: 'M. Manager', team: 'Finance Analytics' },
  'p-pipeline': { id: 'p-pipeline', name: 'quality-engine', team: 'Platform' },
};

const ALL_HUMAN_ROLES = ['DataConsumer', 'DataOwner', 'DataSteward', 'DataEngineer', 'DataOfficeLead', 'Admin'];
const PERSONAS = [
  { persona: 'consumer', personId: 'p-consumer', name: 'L. Analyst', roles: ['DataConsumer'], domains: ['*'] },
  { persona: 'owner', personId: 'p-owner', name: 'Finance Data (F. Owner)', roles: ['DataOwner', 'DataConsumer'], domains: ['FIN'] },
  { persona: 'owner2', personId: 'p-owner2', name: 'Procurement (P. Owner)', roles: ['DataOwner', 'DataConsumer'], domains: ['PROC'] },
  { persona: 'steward', personId: 'p-steward', name: 'S. Steward · Data Office', roles: ['DataSteward', 'DataOfficeLead', 'DataConsumer'], domains: ['*'] },
  { persona: 'engineer', personId: 'p-engineer', name: 'Data Engineering (D. Engineer)', roles: ['DataEngineer', 'DataConsumer'], domains: ['*'] },
  { persona: 'admin', personId: 'p-admin', name: 'Platform Admin', roles: ALL_HUMAN_ROLES, domains: ['*'] },
  { persona: 'pipeline', personId: 'p-pipeline', name: 'quality-engine', roles: ['Pipeline'], domains: ['*'] },
];

// ---------------------------------------------------------------- domains
const DOMAINS = [
  { code: 'FIN', name: 'Finance', owner: 'p-owner', target: 95 },
  { code: 'PROC', name: 'Procurement', owner: 'p-owner2', target: 95 },
  { code: 'CUST', name: 'Customer', owner: 'p-steward', target: 95 },
  { code: 'PPL', name: 'People', owner: 'p-steward', target: 95 },
];
const domainName = (code) => DOMAINS.find((d) => d.code === code)?.name ?? code;

// ---------------------------------------------------------------- datasets
const col = (name, dataType, description, classification = 'INTERNAL', personal = false) => ({ name, dataType, description, classification, personal });
const SPEND_COLUMNS = [
  col('invoice_id', 'string', 'SAP invoice document number'),
  col('invoice_line', 'int', 'Line number within the invoice'),
  col('vendor_id', 'string', 'Vendor master key'),
  col('cost_centre', 'string', 'Cost centre code'),
  col('amount', 'decimal(18,2)', 'Line amount in AUD'),
  col('tax_amount', 'decimal(18,2)', 'GST amount in AUD'),
  col('currency', 'string', 'Original currency (ISO 4217)'),
  col('posting_date', 'date', 'Posting date in the ledger'),
];
const VENDOR_COLUMNS = [
  col('vendor_id', 'string', 'Vendor master key'),
  col('vendor_name', 'string', 'Registered business name'),
  col('tax_id', 'string', 'ABN or tax registration number', 'CONFIDENTIAL'),
  col('supplier_region', 'string', 'Supplier region'),
  col('contact_email', 'string', 'Accounts contact email', 'CONFIDENTIAL', true),
  col('valid_from', 'timestamp', 'SCD2 start'),
  col('valid_to', 'timestamp', 'SCD2 end'),
];
const genericColumns = (key, domain) => [
  col(`${key}_id`, 'string', 'Business key'),
  ...(domain === 'PROC' ? [col('vendor_id', 'string', 'Vendor master key')] : []),
  col('name', 'string', 'Display name'),
  col('status', 'string', 'Record status'),
  col('updated_at', 'timestamp', 'Last change in the source'),
];

// [qualifiedName, description, domain, ownerTeam, ownerId, source, layer, assetType, classification, score, certification, freshnessHours, slaHours, rowCount]
const SEED = [
  ['gold.fact_vendor_spend', 'Spend by invoice line', 'FIN', 'Finance Data', 'p-owner', 'Databricks', 'gold', 'table', 'INTERNAL', 98, 'CERTIFIED', 2, 6, 18_400_000],
  ['gold.dim_vendor', 'Vendor master history', 'PROC', 'Procurement', 'p-owner2', 'Databricks', 'gold', 'table', 'CONFIDENTIAL', 94, 'CERTIFIED', 6, 24, 48_200],
  ['silver.sap_invoice_line', 'Conformed SAP lines', 'FIN', 'Data Engineering', 'p-owner', 'Snowflake', 'silver', 'table', 'INTERNAL', 91, 'IN_REVIEW', 2, 2, 21_900_000],
  ['silver.oracle_po_line', 'Oracle purchase orders', 'PROC', 'Data Engineering', 'p-owner2', 'Azure SQL', 'silver', 'table', 'INTERNAL', 82, 'IN_REVIEW', 24, 24, 3_100_000],
  ['bronze.vendor_files', 'Raw vendor uploads', 'PROC', 'Data Engineering', 'p-owner2', 'ADLS', 'bronze', 'file', 'INTERNAL', 67, 'NOT_CERTIFIED', 4, 24, 912_000],
  ['report.spend_monthly', 'Power BI spend report', 'FIN', 'Finance Analytics', 'p-owner', 'Power BI', 'report', 'report', 'INTERNAL', 96, 'CERTIFIED', 24, 48, null],
  ['gold.fact_contract_sla', 'SLA results by contract', 'PROC', 'Procurement', 'p-owner2', 'Databricks', 'gold', 'table', 'INTERNAL', 89, 'IN_REVIEW', 26, 48, 640_000],
  ['gold.dim_cost_centre', 'Cost centre hierarchy', 'FIN', 'Finance Data', 'p-owner', 'Databricks', 'gold', 'table', 'INTERNAL', 93, 'CERTIFIED', 12, 24, 4_800],
  ['silver.invoice_line', 'Invoice lines from SAP and Oracle', 'FIN', 'Data Engineering', 'p-owner', 'Databricks', 'silver', 'table', 'INTERNAL', 95, 'CERTIFIED', 2, 6, 22_300_000],
  ['silver.vendor', 'Conformed vendor master', 'PROC', 'Data Engineering', 'p-owner2', 'Databricks', 'silver', 'table', 'CONFIDENTIAL', 96, 'CERTIFIED', 6, 24, 51_000],
  ['gold.fact_gl_balance', 'General ledger balances by period', 'FIN', 'Finance Data', 'p-owner', 'Snowflake', 'gold', 'table', 'CONFIDENTIAL', 97, 'CERTIFIED', 5, 24, 2_200_000],
  ['gold.fact_budget', 'Budget and forecast by cost centre', 'FIN', 'Finance Data', 'p-owner', 'Snowflake', 'gold', 'table', 'INTERNAL', 92, 'CERTIFIED', 20, 24, 310_000],
  ['silver.sap_gl_entry', 'Conformed SAP ledger entries', 'FIN', 'Data Engineering', 'p-owner', 'Snowflake', 'silver', 'table', 'INTERNAL', 88, 'IN_REVIEW', 3, 6, 64_000_000],
  ['bronze.sap_bkpf', 'Raw SAP document headers', 'FIN', 'Data Engineering', 'p-owner', 'Snowflake', 'bronze', 'table', 'INTERNAL', 79, 'NOT_CERTIFIED', 1, 6, 9_800_000],
  ['report.cash_position', 'Daily cash position report', 'FIN', 'Finance Analytics', 'p-owner', 'Power BI', 'report', 'report', 'INTERNAL', 94, 'CERTIFIED', 18, 24, null],
  ['gold.fact_payment', 'Vendor payments', 'FIN', 'Finance Data', 'p-owner', 'Azure SQL', 'gold', 'table', 'CONFIDENTIAL', 90, 'SUSPENDED', 30, 24, 5_400_000],
  ['gold.fact_purchase_order', 'Purchase orders by line', 'PROC', 'Procurement', 'p-owner2', 'Azure SQL', 'gold', 'table', 'INTERNAL', 93, 'CERTIFIED', 7, 24, 3_000_000],
  ['gold.dim_contract', 'Supplier contracts', 'PROC', 'Procurement', 'p-owner2', 'Azure SQL', 'gold', 'table', 'CONFIDENTIAL', 91, 'CERTIFIED', 22, 48, 12_400],
  ['silver.ariba_requisition', 'Ariba requisitions', 'PROC', 'Data Engineering', 'p-owner2', 'ADLS', 'silver', 'table', 'INTERNAL', 85, 'NOT_CERTIFIED', 9, 24, 780_000],
  ['report.supplier_scorecard', 'Supplier scorecard', 'PROC', 'Procurement', 'p-owner2', 'Power BI', 'report', 'report', 'INTERNAL', 92, 'CERTIFIED', 24, 48, null],
  ['gold.dim_customer', 'Customer master (SCD2)', 'CUST', 'Customer Data', 'p-steward', 'Snowflake', 'gold', 'table', 'CONFIDENTIAL', 95, 'CERTIFIED', 4, 24, 1_250_000],
  ['gold.fact_sales_order', 'Sales orders by line', 'CUST', 'Customer Data', 'p-steward', 'Snowflake', 'gold', 'table', 'INTERNAL', 94, 'CERTIFIED', 3, 6, 40_100_000],
  ['silver.crm_account', 'CRM accounts', 'CUST', 'Data Engineering', 'p-steward', 'Azure SQL', 'silver', 'table', 'CONFIDENTIAL', 87, 'IN_REVIEW', 8, 24, 1_300_000],
  ['silver.web_session', 'Web sessions (pseudonymised)', 'CUST', 'Data Engineering', 'p-steward', 'ADLS', 'silver', 'file', 'INTERNAL', 83, 'NOT_CERTIFIED', 1, 2, 220_000_000],
  ['bronze.crm_contact', 'Raw CRM contacts', 'CUST', 'Data Engineering', 'p-steward', 'Azure SQL', 'bronze', 'table', 'RESTRICTED', 72, 'NOT_CERTIFIED', 10, 24, 2_900_000],
  ['report.customer_360', 'Customer 360 report', 'CUST', 'Customer Analytics', 'p-steward', 'Power BI', 'report', 'report', 'INTERNAL', 93, 'CERTIFIED', 24, 48, null],
  ['gold.fact_complaint', 'Customer complaints', 'CUST', 'Customer Data', 'p-steward', 'Snowflake', 'gold', 'table', 'CONFIDENTIAL', 89, 'IN_REVIEW', 26, 48, 96_000],
  ['gold.dim_product', 'Product catalogue', 'CUST', 'Customer Data', 'p-steward', 'Snowflake', 'gold', 'table', 'PUBLIC', 98, 'CERTIFIED', 12, 24, 38_000],
  ['silver.loyalty_member', 'Loyalty members', 'CUST', 'Data Engineering', 'p-steward', 'Snowflake', 'silver', 'table', 'RESTRICTED', 90, 'IN_REVIEW', 6, 24, 860_000],
  ['gold.dim_employee', 'Employee master', 'PPL', 'People Data', 'p-steward', 'Azure SQL', 'gold', 'table', 'RESTRICTED', 96, 'CERTIFIED', 20, 24, 8_400],
  ['gold.fact_headcount', 'Headcount by month', 'PPL', 'People Data', 'p-steward', 'Azure SQL', 'gold', 'table', 'CONFIDENTIAL', 97, 'CERTIFIED', 24, 48, 120_000],
  ['silver.workday_position', 'Workday positions', 'PPL', 'Data Engineering', 'p-steward', 'ADLS', 'silver', 'file', 'CONFIDENTIAL', 86, 'NOT_CERTIFIED', 30, 24, 11_000],
  ['report.workforce_plan', 'Workforce planning report', 'PPL', 'People Analytics', 'p-steward', 'Power BI', 'report', 'report', 'CONFIDENTIAL', 91, 'IN_REVIEW', 24, 48, null],
  ['gold.fact_leave', 'Leave balances', 'PPL', 'People Data', 'p-steward', 'Azure SQL', 'gold', 'table', 'RESTRICTED', 93, 'CERTIFIED', 22, 24, 98_000],
  ['silver.timesheet', 'Timesheet entries', 'PPL', 'Data Engineering', 'p-steward', 'Snowflake', 'silver', 'table', 'CONFIDENTIAL', 84, 'NOT_CERTIFIED', 5, 24, 7_300_000],
  ['gold.fact_freight_cost', 'Freight cost by shipment', 'PROC', 'Procurement', 'p-owner2', 'Snowflake', 'gold', 'table', 'INTERNAL', 88, 'IN_REVIEW', 14, 24, 2_700_000],
  ['silver.vendor_bank_detail', 'Vendor bank details (masked)', 'PROC', 'Data Engineering', 'p-owner2', 'Azure SQL', 'silver', 'table', 'RESTRICTED', 95, 'CERTIFIED', 6, 24, 47_000],
  ['gold.fact_accrual', 'Month-end accruals', 'FIN', 'Finance Data', 'p-owner', 'Snowflake', 'gold', 'table', 'INTERNAL', 86, 'IN_REVIEW', 40, 48, 520_000],
  ['bronze.oracle_ap_invoice', 'Raw Oracle AP invoices', 'FIN', 'Data Engineering', 'p-owner', 'Azure SQL', 'bronze', 'table', 'INTERNAL', 81, 'NOT_CERTIFIED', 3, 6, 6_100_000],
  ['report.budget_vs_actual', 'Budget versus actual report', 'FIN', 'Finance Analytics', 'p-owner', 'Power BI', 'report', 'report', 'INTERNAL', 95, 'CERTIFIED', 24, 48, null],
];

const uuid = (i) => `0d7a${String(i).padStart(4, '0')}-5e1f-4c2a-9b3d-${(0xa11ce0000000 + i * 7919).toString(16).slice(-12)}`;

const DATASETS = SEED.map(([qualifiedName, description, domain, owner, ownerId, source, layer, assetType, classification, score, certification, freshnessHours, slaHours, rowCount], i) => {
  const name = qualifiedName.split('.').slice(1).join('.');
  const columns =
    qualifiedName === 'gold.fact_vendor_spend' || qualifiedName === 'silver.invoice_line' || qualifiedName === 'silver.sap_invoice_line'
      ? SPEND_COLUMNS
      : qualifiedName.includes('vendor')
        ? VENDOR_COLUMNS
        : genericColumns(name.replace(/^(fact|dim)_/, ''), domain);
  const certified = certification === 'CERTIFIED' || certification === 'SUSPENDED';
  return {
    id: uuid(i + 1),
    qualifiedName,
    name,
    description,
    domain,
    domainName: domainName(domain),
    owner,
    ownerId,
    steward: 'S. Steward',
    source,
    layer,
    assetType,
    classification,
    qualityScore: score,
    certification,
    freshnessHours,
    freshnessSlaHours: slaHours,
    lastLoadAt: iso(now() - freshnessHours * HOUR - 5 * 60_000),
    rowCount,
    columns,
    sensitiveFields: columns.filter((c) => c.personal).map((c) => c.name),
    certifiedAt: certified ? iso(now() - (60 + i * 5) * DAY) : null,
    certificationExpiresAt: certified ? iso(now() + (305 - i * 5) * DAY) : null,
    order: i,
  };
});
const byQn = new Map(DATASETS.map((d) => [d.qualifiedName, d]));
const findDataset = (key) => DATASETS.find((d) => d.id === key || d.qualifiedName === key);

const TERMS = [
  { id: 't-spend', term: 'Vendor spend', definition: 'Amount paid or payable to a vendor, excluding GST.', domain: 'FIN', datasets: ['gold.fact_vendor_spend', 'report.spend_monthly'] },
  { id: 't-vendor', term: 'Vendor', definition: 'A supplier registered in the vendor master with an active ABN.', domain: 'PROC', datasets: ['gold.dim_vendor', 'silver.vendor'] },
  { id: 't-costcentre', term: 'Cost centre', definition: 'Organisational unit that owns budget and spend.', domain: 'FIN', datasets: ['gold.dim_cost_centre'] },
  { id: 't-sla', term: 'Contract SLA', definition: 'Service level agreed with a supplier in a contract.', domain: 'PROC', datasets: ['gold.fact_contract_sla'] },
];

// ---------------------------------------------------------------- quality
const DIMENSIONS = [
  ['COMPLETENESS', 25],
  ['ACCURACY', 30],
  ['TIMELINESS', 20],
  ['UNIQUENESS', 15],
  ['VALIDITY', 10],
];

function seeded(seed) {
  let s = seed % 2147483647 || 1;
  return () => (s = (s * 48271) % 2147483647) / 2147483647;
}

function trend(base, days, seed, target = 95) {
  const rnd = seeded(seed);
  const out = [];
  for (let i = days - 1; i >= 0; i--) {
    const drift = (i / days) * -1.2; // slow improvement towards today
    const v = Math.min(100, Math.max(0, base + drift + (rnd() - 0.5) * 1.2));
    out.push({ date: iso(now() - i * DAY).slice(0, 10), score: Math.round(v * 10) / 10, target });
  }
  if (out.length) out[out.length - 1].score = base;
  return out;
}

function dimensionsFor(score, seed) {
  const rnd = seeded(seed);
  return DIMENSIONS.map(([dimension, weight]) => ({
    dimension,
    weight,
    score: Math.round(Math.min(100, Math.max(40, score + (rnd() - 0.4) * 10))),
  }));
}

let checkRunSeq = 91000;
const FAILING = [
  ['gold.fact_vendor_spend', 'fin.vendor_spend.total_matches_ledger', 'Total matches SAP ledger', '0.34% difference', 'CRITICAL'],
  ['silver.sap_invoice_line', 'fin.sap_invoice_line.fresh_2h', 'Late data under 2 hours', '3 h 12 min', 'CRITICAL'],
  ['gold.dim_vendor', 'proc.dim_vendor.tax_id_unique', 'Tax ID is unique', '14 duplicates', 'CRITICAL'],
  ['silver.oracle_po_line', 'proc.oracle_po_line.currency_valid', 'Valid currency code', '22 rows', 'MEDIUM'],
  ['bronze.vendor_files', 'proc.vendor_files.schema_matches', 'File schema matches contract', '3 files', 'MEDIUM'],
  ['silver.crm_account', 'cust.crm_account.email_valid', 'Valid email format', '118 rows', 'LOW'],
].map(([qn, ruleKey, check, result, severity], i) => {
  const d = byQn.get(qn);
  return { checkRunId: ++checkRunSeq, datasetId: d.id, dataset: qn, ruleKey, check, result, severity, owner: d.owner, finishedAt: iso(now() - (i + 1) * 47 * 60_000), domain: d.domain };
});

function rulesFor(d) {
  const prefix = `${d.domain.toLowerCase()}.${d.name}`;
  const base = [
    [`${prefix}.key_not_null`, 'Business key is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', true],
    [`${prefix}.key_unique`, 'Business key is unique', 'UNIQUENESS', 'MEDIUM', 'expect_column_values_to_be_unique', false],
    [`${prefix}.fresh`, `Loaded within ${d.freshnessSlaHours} hours`, 'TIMELINESS', 'MEDIUM', 'freshness_within_hours', false],
  ];
  if (d.qualifiedName === 'gold.fact_vendor_spend') {
    base.splice(0, 3,
      ['fin.vendor_spend.invoice_id_not_null', 'Invoice ID is filled', 'COMPLETENESS', 'CRITICAL', 'expect_column_values_to_not_be_null', true],
      ['fin.vendor_spend.total_matches_ledger', 'Total matches SAP ledger', 'ACCURACY', 'CRITICAL', 'reconcile_sum', false],
      ['fin.vendor_spend.invoice_line_unique', 'Invoice line is unique', 'UNIQUENESS', 'MEDIUM', 'expect_compound_columns_to_be_unique', false],
      ['fin.vendor_spend.fresh_6h', 'Loaded within 6 hours', 'TIMELINESS', 'MEDIUM', 'freshness_within_hours', false],
      ['fin.vendor_spend.currency_valid', 'Valid currency code', 'VALIDITY', 'LOW', 'expect_column_values_to_be_in_set', false],
    );
  }
  const failed = new Set(FAILING.filter((f) => f.datasetId === d.id).map((f) => f.ruleKey));
  for (const f of FAILING.filter((x) => x.datasetId === d.id)) {
    if (!base.some((r) => r[0] === f.ruleKey)) base.push([f.ruleKey, f.check, 'VALIDITY', f.severity, 'custom_sql', false]);
  }
  return base.map(([ruleKey, name, dimension, severity, expectationType, blocksPublication], i) => ({
    id: d.order * 10 + i + 1,
    ruleKey,
    version: ruleKey.endsWith('total_matches_ledger') || ruleKey.endsWith('currency_valid') ? 2 : 1,
    dataset: d.qualifiedName,
    name,
    dimension,
    severity,
    expectationType,
    gitPath: `quality-rules/${d.domain.toLowerCase()}/${d.qualifiedName}.yml`,
    gitCommit: '4f9c2e1a7b3d5e6f8a9b0c1d2e3f4a5b6c7d8e9f',
    active: true,
    blocksPublication,
    lastStatus: failed.has(ruleKey) ? 'FAILED' : 'PASSED',
    lastRunAt: iso(now() - (i + 1) * 23 * 60_000),
  }));
}

// ---------------------------------------------------------------- lineage
function lineageFor(d) {
  if (d.qualifiedName === 'gold.fact_vendor_spend') {
    const dsNode = (qn, type, subtitle) => {
      const x = byQn.get(qn);
      return { id: `n-${qn}`, name: qn, type, subtitle, datasetId: x?.id ?? null, certification: x?.certification ?? null, qualityScore: x?.qualityScore ?? null };
    };
    const nodes = [
      { id: 'n-sap', name: 'SAP BKPF, BSEG', type: 'source', subtitle: 'Source', datasetId: byQn.get('bronze.sap_bkpf').id },
      { id: 'n-oracle', name: 'Oracle invoices', type: 'source', subtitle: 'Source', datasetId: byQn.get('bronze.oracle_ap_invoice').id },
      { id: 'n-vendor-master', name: 'Vendor master', type: 'source', subtitle: 'Source', datasetId: null },
      dsNode('silver.invoice_line', 'job', 'Databricks job'),
      dsNode('silver.vendor', 'job', 'Databricks job'),
      dsNode('gold.fact_vendor_spend', 'dataset', 'Gold table'),
      { id: 'n-spend-report', name: 'Spend report', type: 'report', subtitle: 'Power BI', datasetId: byQn.get('report.spend_monthly').id },
      { id: 'n-supplier-scorecard', name: 'Supplier scorecard', type: 'report', subtitle: 'Power BI', datasetId: byQn.get('report.supplier_scorecard').id },
    ].map((n) => ({ certification: null, qualityScore: null, ...n, ...(n.datasetId ? { certification: DATASETS.find((x) => x.id === n.datasetId).certification, qualityScore: DATASETS.find((x) => x.id === n.datasetId).qualityScore } : {}) }));
    const edges = [
      ['n-sap', 'n-silver.invoice_line'],
      ['n-oracle', 'n-silver.invoice_line'],
      ['n-vendor-master', 'n-silver.vendor'],
      ['n-silver.invoice_line', 'n-gold.fact_vendor_spend'],
      ['n-silver.vendor', 'n-gold.fact_vendor_spend'],
      ['n-gold.fact_vendor_spend', 'n-spend-report'],
      ['n-gold.fact_vendor_spend', 'n-supplier-scorecard'],
    ].map(([from, to]) => ({ from, to }));
    return { focus: 'n-gold.fact_vendor_spend', nodes, edges };
  }
  const focus = { id: `n-${d.qualifiedName}`, name: d.qualifiedName, type: d.layer === 'report' ? 'report' : 'dataset', subtitle: `${d.source} ${d.assetType}`, datasetId: d.id, certification: d.certification, qualityScore: d.qualityScore };
  const source = { id: `n-src-${d.name}`, name: `${d.source} ${d.name.replace(/^(fact|dim)_/, '')}`, type: 'source', subtitle: 'Source', datasetId: null, certification: null, qualityScore: null };
  const job = { id: `n-job-${d.name}`, name: `load_${d.name}`, type: 'job', subtitle: 'Databricks job', datasetId: null, certification: null, qualityScore: null };
  const nodes = [source, job, focus];
  const edges = [{ from: source.id, to: job.id }, { from: job.id, to: focus.id }];
  const report = DATASETS.find((x) => x.layer === 'report' && x.domain === d.domain && x.id !== d.id);
  if (report && d.layer !== 'report') {
    nodes.push({ id: `n-${report.qualifiedName}`, name: report.description, type: 'report', subtitle: 'Power BI', datasetId: report.id, certification: report.certification, qualityScore: report.qualityScore });
    edges.push({ from: focus.id, to: `n-${report.qualifiedName}` });
  }
  return { focus: focus.id, nodes, edges };
}

function impactFor(d) {
  if (d.qualifiedName === 'gold.fact_vendor_spend') {
    return [
      { asset: 'Spend report', type: 'Power BI', owner: 'Finance Analytics', users30d: 184 },
      { asset: 'Supplier scorecard', type: 'Power BI', owner: 'Procurement', users30d: 63 },
      { asset: 'Budget forecast', type: 'Snowflake view', owner: 'FP&A', users30d: 21 },
    ];
  }
  const l = lineageFor(d);
  return l.nodes.filter((n) => n.type === 'report').map((n, i) => ({ asset: n.name, type: 'Power BI', owner: d.owner, users30d: 40 + i * 17 }));
}

function changesFor(d) {
  if (d.qualifiedName === 'gold.fact_vendor_spend') {
    return [
      { at: '2026-10-21T03:10:00Z', summary: 'Added tax_amount' },
      { at: '2026-10-02T01:45:00Z', summary: 'Changed currency rule' },
      { at: '2026-09-15T05:00:00Z', summary: 'Owner confirmed' },
    ];
  }
  return [{ at: iso(now() - 12 * DAY), summary: 'Description updated' }];
}

// ---------------------------------------------------------------- issues (screen 4)
const ISSUE_SEED = [
  // id, title, dataset, severity, ownerId, assigneeId, slaHoursFromNow, status, origin
  ['DQ-1042', 'Spend total differs from ledger', 'gold.fact_vendor_spend', 'CRITICAL', 'p-owner', 'p-steward', -3, 'INVESTIGATING', 'CHECK'],
  ['DQ-1039', 'Duplicate vendor tax IDs', 'gold.dim_vendor', 'CRITICAL', 'p-owner2', 'p-steward', -1, 'INVESTIGATING', 'CHECK'],
  ['DQ-1037', 'Invoice feed late', 'silver.sap_invoice_line', 'CRITICAL', 'p-engineer', 'p-engineer', 2, 'FIX_IN_TEST', 'CHECK'],
  ['DQ-1031', 'Invalid currency codes', 'silver.oracle_po_line', 'MEDIUM', 'p-engineer', 'p-engineer', 50, 'ASSIGNED', 'CHECK'],
  ['DQ-1028', 'Missing cost centre names', 'gold.dim_cost_centre', 'MEDIUM', 'p-owner', 'p-steward', 74, 'ASSIGNED', 'MANUAL'],
  ['DQ-1024', 'Old values in supplier region', 'gold.dim_vendor', 'LOW', 'p-owner2', 'p-owner2', 146, 'WAITING_ON_SOURCE', 'MANUAL'],
  ['DQ-1019', 'Unclear column descriptions', 'gold.fact_contract_sla', 'LOW', 'p-owner2', 'p-steward', 194, 'ASSIGNED', 'MANUAL'],
  ['DQ-1041', 'Vendor file schema changed', 'bronze.vendor_files', 'MEDIUM', 'p-engineer', 'p-engineer', -20, 'INVESTIGATING', 'CHECK'],
  ['DQ-1040', 'Email format errors in CRM', 'silver.crm_account', 'LOW', 'p-steward', null, 210, 'OPEN', 'CHECK'],
  ['DQ-1038', 'Payment batch not reconciled', 'gold.fact_payment', 'MEDIUM', 'p-owner', 'p-owner', -6, 'ASSIGNED', 'CHECK'],
  ['DQ-1036', 'Accruals missing for October', 'gold.fact_accrual', 'MEDIUM', 'p-owner', null, 30, 'OPEN', 'MANUAL'],
  ['DQ-1035', 'Freight costs double counted', 'gold.fact_freight_cost', 'MEDIUM', 'p-owner2', 'p-engineer', 60, 'INVESTIGATING', 'MANUAL'],
  ['DQ-1034', 'Timesheet hours over 24', 'silver.timesheet', 'LOW', 'p-steward', 'p-engineer', 170, 'ASSIGNED', 'CHECK'],
  ['DQ-1033', 'Workday positions late', 'silver.workday_position', 'MEDIUM', 'p-steward', 'p-engineer', 18, 'ASSIGNED', 'CHECK'],
  ['DQ-1032', 'Complaint category blank', 'gold.fact_complaint', 'LOW', 'p-steward', null, 230, 'OPEN', 'MANUAL'],
  ['DQ-1030', 'Web sessions missing device type', 'silver.web_session', 'LOW', 'p-steward', 'p-engineer', 120, 'WAITING_ON_SOURCE', 'CHECK'],
  ['DQ-1029', 'Requisition approver blank', 'silver.ariba_requisition', 'MEDIUM', 'p-owner2', 'p-steward', 40, 'ASSIGNED', 'MANUAL'],
  ['DQ-1027', 'GL entries with future dates', 'silver.sap_gl_entry', 'MEDIUM', 'p-owner', 'p-engineer', 66, 'FIX_IN_TEST', 'CHECK'],
  ['DQ-1026', 'Budget version label wrong', 'gold.fact_budget', 'LOW', 'p-owner', null, 150, 'OPEN', 'MANUAL'],
  ['DQ-1025', 'Duplicate SAP headers', 'bronze.sap_bkpf', 'MEDIUM', 'p-engineer', 'p-engineer', 0, 'RESOLVED', 'CHECK'],
  ['DQ-1023', 'Leave balance negative', 'gold.fact_leave', 'MEDIUM', 'p-steward', 'p-steward', 0, 'CLOSED', 'CHECK'],
  ['DQ-1022', 'Loyalty tier codes unknown', 'silver.loyalty_member', 'LOW', 'p-steward', null, 0, 'RESOLVED', 'CHECK'],
  ['DQ-1021', 'PO line totals off by cents', 'gold.fact_purchase_order', 'LOW', 'p-owner2', 'p-owner2', 0, 'CLOSED', 'CHECK'],
  ['DQ-1020', 'Headcount missing contractors', 'gold.fact_headcount', 'MEDIUM', 'p-steward', 'p-steward', 0, 'RESOLVED', 'MANUAL'],
];
const SEV_RANK = { CRITICAL: 0, MEDIUM: 1, LOW: 2 };
const SLA_HOURS = { CRITICAL: 4, MEDIUM: 3 * 8, LOW: 10 * 8 };
let issueSeq = 1042;
const ISSUES = ISSUE_SEED.map(([id, title, qn, severity, ownerId, assigneeId, slaH, status, origin], i) => {
  const d = byQn.get(qn);
  const closed = status === 'RESOLVED' || status === 'CLOSED';
  const createdAt = iso(now() - (slaH < 0 ? 8 : 26 + i * 9) * HOUR);
  return {
    id,
    title,
    description: `${title}. Raised ${origin === 'CHECK' ? 'by a failed quality check' : 'by a data user'} on ${qn}.`,
    datasetId: d.id,
    dataset: qn,
    severity,
    ownerId,
    owner: d.owner,
    assigneeId,
    slaDueAt: iso(closed ? now() - 2 * DAY : now() + slaH * HOUR),
    status,
    origin,
    createdAt,
    resolvedAt: closed ? iso(now() - 3 * DAY) : null,
    rootCause: closed ? 'Source extract re-run after a schema fix.' : null,
    servicenowRef: severity === 'CRITICAL' ? `INC00${48210 + i}` : null,
    history: [
      { at: createdAt, actor: origin === 'CHECK' ? 'quality-engine' : 'L. Analyst', fromStatus: null, toStatus: 'OPEN', note: origin === 'CHECK' ? 'Created from a failed check' : null },
      ...(status !== 'OPEN' ? [{ at: iso(Date.parse(createdAt) + HOUR), actor: 'S. Steward', fromStatus: 'OPEN', toStatus: status, note: null }] : []),
    ],
  };
});

const OPEN_STATUSES = new Set(['OPEN', 'ASSIGNED', 'INVESTIGATING', 'FIX_IN_TEST', 'WAITING_ON_SOURCE']);

function slaOf(issue) {
  if (!OPEN_STATUSES.has(issue.status)) return { slaState: 'OK', slaText: issue.status === 'CLOSED' ? 'Closed' : 'Resolved' };
  const h = (Date.parse(issue.slaDueAt) - now()) / HOUR;
  if (h < 0) {
    const p = -h;
    return { slaState: 'PAST', slaText: p < 24 ? `Past by ${Math.max(1, Math.round(p))} h` : `Past by ${Math.round(p / 24)} d` };
  }
  if (h < 8) return { slaState: 'DUE', slaText: `${Math.max(1, Math.round(h))} h left` };
  const days = Math.max(1, Math.round(h / 24));
  return { slaState: 'OK', slaText: days === 1 ? '1 day left' : `${days} days left` };
}

function issueView(i) {
  return {
    id: i.id,
    title: i.title,
    dataset: i.dataset,
    datasetId: i.datasetId,
    severity: i.severity,
    owner: i.owner,
    assignee: i.assigneeId ? PEOPLE[i.assigneeId].name : null,
    slaDueAt: i.slaDueAt,
    ...slaOf(i),
    status: i.status,
    origin: i.origin,
    createdAt: i.createdAt,
    servicenowRef: i.servicenowRef,
  };
}
const issueDetail = (i) => ({ ...issueView(i), description: i.description, rootCause: i.rootCause, history: i.history });

// ---------------------------------------------------------------- approvals (screen 5)
let approvalSeq = 2004;
const APPROVALS = [
  ['AR-2001', 'ACCESS', 'analyst role', 'gold.dim_vendor', 'p-consumer', 2 * DAY, 'LOW', { role: 'analyst', justification: 'Monthly supplier spend analysis for Finance Analytics.' }, null],
  ['AR-2002', 'CERTIFICATION', 'Certification', 'silver.sap_invoice_line', 'p-engineer', DAY, 'MEDIUM', { justification: 'Rules are in place and the 30-day score is above 90.' }, null],
  ['AR-2003', 'SCHEMA_CHANGE', 'remove column', 'gold.fact_contract_sla', 'p-engineer', 4 * HOUR, 'HIGH', { change: 'Remove sla_band', justification: 'Column replaced by sla_tier in October.' }, { downstreamAssets: 6, ownersNotified: '4 of 6', tests: 'Passed', plannedRelease: iso(now() + 21 * DAY).slice(0, 10), rollback: 'Restore Delta version' }],
  ['AR-2004', 'ACCESS', 'export role', 'report.spend_monthly', 'p-manager', 4 * HOUR, 'MEDIUM', { role: 'export', justification: 'Board pack needs the spend extract.' }, null],
].map(([id, type, summary, qn, requestedById, ageMs, risk, detail, impact]) => {
  const d = byQn.get(qn);
  return { id, type, summary, datasetId: d.id, dataset: qn, requestedById, requestedAt: iso(now() - ageMs), risk, status: 'PENDING', detail, impact, history: [{ at: iso(now() - ageMs), actor: PEOPLE[requestedById].name, action: 'SUBMITTED', note: null }], decidedAt: null, decisionReason: null };
});

function ageText(isoAt) {
  const h = (now() - Date.parse(isoAt)) / HOUR;
  if (h < 1) return `${Math.max(1, Math.round(h * 60))} min`;
  if (h < 24) return `${Math.round(h)} h`;
  const d = Math.floor(h / 24);
  return d === 1 ? '1 day' : `${d} days`;
}

function certificationChecks(d) {
  const rules = rulesFor(d);
  const openCritical = ISSUES.some((i) => i.datasetId === d.id && i.severity === 'CRITICAL' && OPEN_STATUSES.has(i.status));
  return [
    { name: 'Named owner', ok: !!d.ownerId },
    { name: 'Description', ok: !!d.description },
    { name: 'Classification', ok: !!d.classification },
    { name: 'Lineage', ok: true },
    { name: 'Active critical checks', ok: rules.some((r) => r.severity === 'CRITICAL' && r.active) },
    { name: '30-day score of 90 or more', ok: d.qualityScore >= 90 },
    { name: 'No open critical issues', ok: !openCritical },
  ];
}

const approvalView = (a) => ({
  id: a.id,
  type: a.type,
  summary: a.summary,
  dataset: a.dataset,
  datasetId: a.datasetId,
  requestedBy: PEOPLE[a.requestedById]?.team === 'Data Engineering' ? 'Data Engineering' : PEOPLE[a.requestedById]?.name ?? a.requestedById,
  requestedById: a.requestedById,
  requestedAt: a.requestedAt,
  age: ageText(a.requestedAt),
  risk: a.risk,
  status: a.status,
});
const approvalDetail = (a) => {
  const d = DATASETS.find((x) => x.id === a.datasetId);
  return {
    ...approvalView(a),
    detail: a.detail,
    impact: a.impact,
    checks: a.type === 'CERTIFICATION' ? certificationChecks(d) : [],
    history: a.history,
  };
};

// ---------------------------------------------------------------- admin
const MESSAGES = [];
const EVENTS = [];
const AUDIT = [];
let msgSeq = 0;
function addMessage(channel, subject, status = 'SENT', externalRef = null, at = now()) {
  MESSAGES.unshift({ id: ++msgSeq, channel, subject, status, externalRef, createdAt: iso(at), payloadJson: JSON.stringify({ subject }) });
}
function addEvent(type, subject, data, at = now()) {
  EVENTS.unshift({ id: `evt-${EVENTS.length + 1}`, type, subject, dataJson: JSON.stringify(data), createdAt: iso(at), status: 'SENT' });
}
function audit(actor, action, entity, entityId, detail = {}, at = now()) {
  AUDIT.unshift({ at: iso(at), actor, action, entity, entityId, detailJson: JSON.stringify(detail) });
}
for (const [i, f] of FAILING.entries()) {
  const at = Date.parse(f.finishedAt);
  addEvent('DataTrust.Quality.CheckFailed', f.dataset, { ruleKey: f.ruleKey, severity: f.severity, result: f.result }, at);
  if (f.severity === 'CRITICAL') {
    addMessage('SERVICENOW', `P2 incident: ${f.check} failed on ${f.dataset}`, 'SENT', `INC00${48210 + i}`, at);
    addMessage('TEAMS', `Critical check failed: ${f.check} (${f.dataset})`, 'SENT', null, at);
  }
}
addEvent('DataTrust.Certification.Suspended', 'gold.fact_payment', { reason: 'Critical check failed' }, now() - 6 * HOUR);
audit('quality-engine', 'RULE_SYNC', 'quality_rule', 'batch', { created: 0, versioned: 2, deactivated: 0, unchanged: 141 }, now() - 5 * HOUR);
audit('S. Steward', 'CERTIFIED', 'dataset', 'gold.dim_cost_centre', { score30d: 93.4 }, now() - 3 * DAY);
audit('quality-engine', 'CERTIFICATION_SUSPENDED', 'dataset', 'gold.fact_payment', { rule: 'fin.payment.batch_reconciled' }, now() - 6 * HOUR);

// ---------------------------------------------------------------- helpers
function personaFromRequest(req) {
  const h = req.headers['authorization'] ?? '';
  const m = /^Bearer mock\.([a-z0-9]+)\./.exec(h);
  return m ? PERSONAS.find((p) => p.persona === m[1]) ?? null : null;
}
const hasRole = (p, ...roles) => roles.some((r) => p.roles.includes(r));
const canSeeDomain = (p, code) => p.domains.includes('*') || p.domains.includes(code);
function visible(p, d) {
  if (!canSeeDomain(p, d.domain)) return false;
  if (d.classification !== 'RESTRICTED') return true;
  const domain = DOMAINS.find((x) => x.code === d.domain);
  return hasRole(p, 'DataSteward', 'Admin') || domain?.owner === p.personId;
}

function summary(d) {
  return {
    id: d.id,
    qualifiedName: d.qualifiedName,
    name: d.name,
    description: d.description,
    domain: d.domain,
    domainName: d.domainName,
    owner: d.owner,
    source: d.source,
    layer: d.layer,
    qualityScore: d.qualityScore,
    certification: d.certification,
    freshnessHours: d.freshnessHours,
    lastLoadAt: d.lastLoadAt,
  };
}
function detail(d) {
  return {
    ...summary(d),
    steward: d.steward,
    classification: d.classification,
    rowCount: d.rowCount,
    sensitiveFields: d.sensitiveFields,
    certifiedAt: d.certifiedAt,
    certificationExpiresAt: d.certificationExpiresAt,
    freshnessSlaHours: d.freshnessSlaHours,
    columns: d.columns,
    terms: TERMS.filter((t) => t.datasets.includes(d.qualifiedName)).map(({ id, term, definition }) => ({ id, term, definition })),
    activeRules: rulesFor(d).length,
  };
}

function send(res, status, body, type = 'application/json') {
  const data = body === undefined ? '' : JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store' });
  res.end(data);
}
const problem = (res, status, title, detailText, extra = {}) =>
  send(res, status, { type: 'about:blank', title, status, detail: detailText, ...extra }, 'application/problem+json');

function paged(items, url, defaultSize = 25) {
  const page = Math.max(0, Number(url.searchParams.get('page') ?? 0) || 0);
  const size = Math.min(200, Math.max(1, Number(url.searchParams.get('size') ?? defaultSize) || defaultSize));
  return { items: items.slice(page * size, page * size + size), total: items.length, page, size };
}

async function readBody(req) {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  if (!chunks.length) return {};
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    return null;
  }
}

function facet(items, key, labelFn) {
  const counts = new Map();
  for (const d of items) counts.set(d[key], (counts.get(d[key]) ?? 0) + 1);
  return [...counts.entries()]
    .sort((a, b) => b[1] - a[1])
    .map(([value, count]) => ({ value, ...(labelFn ? { label: labelFn(value) } : {}), count }));
}
const CERT_LABEL = { CERTIFIED: 'Certified', IN_REVIEW: 'In review', NOT_CERTIFIED: 'Not certified', SUSPENDED: 'Suspended' };

function domainScore(code, list) {
  const ds = list.filter((d) => d.domain === code);
  return ds.length ? Math.round((ds.reduce((s, d) => s + d.qualityScore, 0) / ds.length) * 10) / 10 : null;
}

// ---------------------------------------------------------------- routes
const routes = [];
const route = (method, pattern, handler, opts = {}) => {
  const keys = [];
  const re = new RegExp('^' + pattern.replace(/:(\w+)/g, (_, k) => (keys.push(k), '([^/]+)')) + '$');
  routes.push({ method, re, keys, handler, public: !!opts.public });
};

route('GET', '/api/v1/auth/dev-personas', (_req, res) => send(res, 200, PERSONAS.map(({ persona, name, roles, domains }) => ({ persona, name, roles, domains }))), { public: true });
route('POST', '/api/v1/auth/dev-token', async (req, res) => {
  const body = await readBody(req);
  const p = PERSONAS.find((x) => x.persona === body?.persona);
  if (!p) return problem(res, 400, 'Bad request', 'Unknown persona.');
  send(res, 200, { token: `mock.${p.persona}.${Math.random().toString(36).slice(2)}`, expiresAt: iso(now() + 8 * HOUR) });
}, { public: true });

route('GET', '/api/v1/me', (_req, res, { p }) => send(res, 200, { id: p.personId, name: p.name, roles: p.roles, domains: p.domains }));

route('GET', '/api/v1/search', (_req, res, { p, url }) => {
  const q = (url.searchParams.get('q') ?? '').trim().toLowerCase();
  const tokens = q.split(/\s+/).filter(Boolean);
  const scope = DATASETS.filter((d) => visible(p, d));
  const hay = (d) =>
    [d.qualifiedName, d.name, d.description, d.owner, ...d.columns.map((c) => c.name), ...TERMS.filter((t) => t.datasets.includes(d.qualifiedName)).map((t) => t.term)]
      .join(' ')
      .toLowerCase();
  const matched = tokens.length
    ? scope
        .map((d) => ({ d, hits: tokens.filter((t) => hay(d).includes(t)).length }))
        .filter((x) => x.hits > 0)
        .sort((a, b) => a.d.order - b.d.order)
        .map((x) => x.d)
    : scope;
  const f = { domain: url.searchParams.get('domain'), certification: url.searchParams.get('certification'), source: url.searchParams.get('source') };
  const filtered = matched.filter(
    (d) => (!f.domain || d.domain === f.domain) && (!f.certification || d.certification === f.certification) && (!f.source || d.source === f.source),
  );
  // Facet counts: each facet is counted over the results with the *other* filters applied.
  const without = (key) => matched.filter((d) => Object.entries(f).every(([k, v]) => k === key || !v || d[k] === v));
  const page = paged(filtered, url);
  send(res, 200, {
    ...page,
    items: page.items.map(summary),
    facets: {
      domain: facet(without('domain'), 'domain', domainName),
      certification: facet(without('certification'), 'certification', (v) => CERT_LABEL[v] ?? v),
      source: facet(without('source'), 'source'),
    },
    terms: tokens.length ? TERMS.filter((t) => tokens.some((x) => t.term.toLowerCase().includes(x))).map(({ id, term, definition }) => ({ id, term, definition })) : [],
    owners: tokens.length ? Object.values(PEOPLE).filter((o) => o.id !== 'p-pipeline' && tokens.some((x) => `${o.name} ${o.team}`.toLowerCase().includes(x))).map(({ id, name, team }) => ({ id, name, team })) : [],
  });
});

function withDataset(handler) {
  return (req, res, ctx) => {
    const d = findDataset(decodeURIComponent(ctx.params.id));
    if (!d || !visible(ctx.p, d)) return problem(res, 404, 'Not found', 'Dataset not found or not visible to you.');
    return handler(req, res, { ...ctx, d });
  };
}

route('GET', '/api/v1/datasets/:id', withDataset((_req, res, { d }) => send(res, 200, detail(d))));
route('GET', '/api/v1/datasets/:id/quality', withDataset((_req, res, { d, url }) => {
  const days = Math.min(365, Number(url.searchParams.get('days') ?? 90) || 90);
  const t = trend(d.qualityScore, days, d.order + 7);
  const last30 = t.slice(-30);
  send(res, 200, {
    score: d.qualityScore,
    score30d: Math.round((last30.reduce((s, x) => s + x.score, 0) / last30.length) * 10) / 10,
    trend: t,
    dimensions: dimensionsFor(d.qualityScore, d.order + 3),
    failingChecks: FAILING.filter((f) => f.datasetId === d.id),
    rules: rulesFor(d),
  });
}));
route('GET', '/api/v1/datasets/:id/lineage', withDataset((_req, res, { d }) => send(res, 200, lineageFor(d))));
route('GET', '/api/v1/datasets/:id/impact', withDataset((_req, res, { d }) => send(res, 200, impactFor(d))));
route('GET', '/api/v1/datasets/:id/changes', withDataset((_req, res, { d }) => send(res, 200, changesFor(d))));

route('GET', '/api/v1/glossary', (_req, res, { url }) => {
  const q = (url.searchParams.get('q') ?? '').toLowerCase();
  send(res, 200, TERMS.filter((t) => !q || t.term.toLowerCase().includes(q)).map((t) => ({
    id: t.id, term: t.term, definition: t.definition, domain: t.domain, steward: 'S. Steward',
    datasets: t.datasets.map((qn) => ({ id: byQn.get(qn).id, qualifiedName: qn })),
  })));
});

route('GET', '/api/v1/domains', (_req, res, { p }) => {
  const list = DATASETS.filter((d) => visible(p, d));
  send(res, 200, DOMAINS.filter((d) => canSeeDomain(p, d.code)).map((d) => ({
    code: d.code, name: d.name, datasetCount: list.filter((x) => x.domain === d.code).length,
    score: d.code === 'FIN' ? 93 : domainScore(d.code, DATASETS), target: d.target,
  })));
});

route('GET', '/api/v1/domains/:code/scorecard', (_req, res, { p, params, url }) => {
  const code = params.code.toUpperCase();
  const domain = DOMAINS.find((d) => d.code === code);
  if (!domain) return problem(res, 404, 'Not found', `Unknown domain ${code}.`);
  if (!canSeeDomain(p, code)) return problem(res, 403, 'Forbidden', 'You cannot see this domain.');
  const days = Math.min(365, Number(url.searchParams.get('days') ?? 180) || 180);
  const ds = DATASETS.filter((d) => d.domain === code);
  if (code === 'FIN') {
    // Numbers as in the quality scorecard mock-up (screen 2).
    return send(res, 200, {
      domain: 'FIN', domainName: 'Finance', overallScore: 93, target: 95, checksToday: 4218, passRateToday: 97.1,
      criticalFailures: 3, criticalPastSla: 2, certifiedPct: 76, certifiedChange90d: 4,
      trend: trend(93, days, 11),
      dimensions: [['COMPLETENESS', 97, 25], ['ACCURACY', 95, 30], ['TIMELINESS', 90, 20], ['UNIQUENESS', 99, 15], ['VALIDITY', 92, 10]].map(([dimension, score, weight]) => ({ dimension, score, weight })),
      failingChecks: FAILING.slice(0, 4).map(({ domain: _d, ...f }) => f),
    });
  }
  const score = domainScore(code, ds);
  const failing = FAILING.filter((f) => f.domain === code).map(({ domain: _d, ...f }) => f);
  send(res, 200, {
    domain: code, domainName: domain.name, overallScore: score, target: domain.target,
    checksToday: ds.length * 96, passRateToday: Math.round((100 - failing.length * 0.7) * 10) / 10,
    criticalFailures: failing.filter((f) => f.severity === 'CRITICAL').length,
    criticalPastSla: ISSUES.filter((i) => i.severity === 'CRITICAL' && OPEN_STATUSES.has(i.status) && slaOf(i).slaState === 'PAST' && DATASETS.find((d) => d.id === i.datasetId).domain === code).length,
    certifiedPct: Math.round((ds.filter((d) => d.certification === 'CERTIFIED').length / ds.length) * 100),
    certifiedChange90d: 2,
    trend: trend(score, days, code.length * 13),
    dimensions: dimensionsFor(score, code.charCodeAt(0)),
    failingChecks: failing,
  });
});

route('GET', '/api/v1/rules', (_req, res, { p, url }) => {
  const id = url.searchParams.get('datasetId');
  const list = DATASETS.filter((d) => visible(p, d) && (!id || d.id === id || d.qualifiedName === id));
  send(res, 200, list.flatMap(rulesFor));
});

route('GET', '/api/v1/check-runs', (_req, res, { url }) => {
  const id = url.searchParams.get('datasetId');
  const status = url.searchParams.get('status');
  const runs = DATASETS.filter((d) => !id || d.id === id).flatMap((d) =>
    rulesFor(d).map((r, i) => ({ id: d.order * 100 + i, runId: 'run-20261228-01', ruleKey: r.ruleKey, datasetId: d.id, dataset: d.qualifiedName, status: r.lastStatus, startedAt: r.lastRunAt, finishedAt: r.lastRunAt, checkScore: r.lastStatus === 'PASSED' ? 100 : 62 })),
  ).filter((r) => !status || r.status === status);
  send(res, 200, paged(runs, url));
});

// Issues
function issuesFor(p) {
  return ISSUES.filter((i) => visible(p, DATASETS.find((d) => d.id === i.datasetId)));
}
const isMine = (p, i) => i.assigneeId === p.personId;

route('GET', '/api/v1/issues/summary', (_req, res, { p }) => {
  const open = issuesFor(p).filter((i) => OPEN_STATUSES.has(i.status));
  send(res, 200, { open: open.length, mine: open.filter((i) => isMine(p, i)).length, pastSla: open.filter((i) => slaOf(i).slaState === 'PAST').length });
});
route('GET', '/api/v1/issues', (_req, res, { p, url }) => {
  const status = url.searchParams.get('status') ?? 'open';
  const domain = url.searchParams.get('domain');
  const severity = url.searchParams.get('severity');
  let list = issuesFor(p).filter((i) =>
    status === 'all' ? true : status === 'open' ? OPEN_STATUSES.has(i.status) : i.status === status.toUpperCase(),
  );
  if (url.searchParams.get('mine') === 'true') list = list.filter((i) => isMine(p, i));
  if (url.searchParams.get('pastSla') === 'true') list = list.filter((i) => slaOf(i).slaState === 'PAST');
  if (domain) list = list.filter((i) => DATASETS.find((d) => d.id === i.datasetId).domain === domain);
  if (severity) list = list.filter((i) => i.severity === severity);
  list.sort((a, b) => SEV_RANK[a.severity] - SEV_RANK[b.severity] || Date.parse(a.slaDueAt) - Date.parse(b.slaDueAt));
  const page = paged(list, url);
  send(res, 200, { ...page, items: page.items.map(issueView) });
});
route('POST', '/api/v1/issues', async (req, res, { p }) => {
  const body = await readBody(req);
  const d = body && findDataset(body.datasetId);
  if (!body?.title || !d || !['CRITICAL', 'MEDIUM', 'LOW'].includes(body.severity)) {
    return problem(res, 400, 'Bad request', 'title, datasetId and severity (CRITICAL, MEDIUM, LOW) are required.');
  }
  if (!visible(p, d)) return problem(res, 404, 'Not found', 'Dataset not found or not visible to you.');
  const id = `DQ-${++issueSeq}`;
  const issue = {
    id, title: body.title, description: body.description ?? '', datasetId: d.id, dataset: d.qualifiedName, severity: body.severity,
    ownerId: d.ownerId, owner: d.owner, assigneeId: null, slaDueAt: iso(now() + SLA_HOURS[body.severity] * HOUR * (body.severity === 'CRITICAL' ? 1 : 3)),
    status: 'OPEN', origin: 'MANUAL', createdAt: iso(now()), resolvedAt: null, rootCause: null, servicenowRef: body.severity === 'CRITICAL' ? `INC00${49000 + issueSeq}` : null,
    history: [{ at: iso(now()), actor: PEOPLE[p.personId].name, fromStatus: null, toStatus: 'OPEN', note: 'Reported in the portal' }],
  };
  ISSUES.unshift(issue);
  if (body.severity === 'CRITICAL') addMessage('SERVICENOW', `P2 incident: ${body.title} (${d.qualifiedName})`, 'SENT', issue.servicenowRef);
  addMessage('TEAMS', `New ${body.severity.toLowerCase()} issue ${id}: ${body.title}`);
  audit(PEOPLE[p.personId].name, 'ISSUE_CREATED', 'data_issue', id, { severity: body.severity });
  send(res, 201, issueView(issue));
});
route('GET', '/api/v1/issues/:id', (_req, res, { p, params }) => {
  const i = issuesFor(p).find((x) => x.id === decodeURIComponent(params.id));
  if (!i) return problem(res, 404, 'Not found', 'Issue not found.');
  send(res, 200, issueDetail(i));
});
route('PATCH', '/api/v1/issues/:id', async (req, res, { p, params }) => {
  const i = issuesFor(p).find((x) => x.id === decodeURIComponent(params.id));
  if (!i) return problem(res, 404, 'Not found', 'Issue not found.');
  if (!hasRole(p, 'DataOwner', 'DataSteward', 'DataEngineer', 'Admin')) return problem(res, 403, 'Forbidden', 'Only owners, stewards and engineers can change issues.');
  const body = await readBody(req);
  if (!body) return problem(res, 400, 'Bad request', 'Invalid JSON.');
  const rootCause = body.rootCause ?? i.rootCause;
  const resolving = body.status === 'RESOLVED' || body.status === 'CLOSED';
  if (resolving && i.severity === 'CRITICAL' && !rootCause) {
    return problem(res, 422, 'Unprocessable', 'A root cause is required to resolve a critical issue.');
  }
  const actor = PEOPLE[p.personId].name;
  if (body.rootCause !== undefined) i.rootCause = body.rootCause;
  if (body.assigneeId) {
    if (!PEOPLE[body.assigneeId]) return problem(res, 400, 'Bad request', 'Unknown assignee.');
    i.assigneeId = body.assigneeId;
    i.history.push({ at: iso(now()), actor, fromStatus: i.status, toStatus: i.status === 'OPEN' ? 'ASSIGNED' : i.status, note: `Assigned to ${PEOPLE[body.assigneeId].name}` });
    if (i.status === 'OPEN') i.status = 'ASSIGNED';
  }
  if (body.status && body.status !== i.status) {
    i.history.push({ at: iso(now()), actor, fromStatus: i.status, toStatus: body.status, note: body.note ?? null });
    i.status = body.status;
    if (resolving) i.resolvedAt = iso(now());
  } else if (body.note) {
    i.history.push({ at: iso(now()), actor, fromStatus: null, toStatus: null, note: body.note });
  }
  audit(actor, 'ISSUE_UPDATED', 'data_issue', i.id, body);
  send(res, 200, issueDetail(i));
});

// Approvals
const canDecideFor = (p, a) => {
  if (hasRole(p, 'Admin', 'DataSteward')) return true;
  const d = DATASETS.find((x) => x.id === a.datasetId);
  return hasRole(p, 'DataOwner') && DOMAINS.find((x) => x.code === d.domain)?.owner === p.personId && a.type !== 'CERTIFICATION';
};
route('GET', '/api/v1/approvals', (_req, res, { p, url }) => {
  const status = url.searchParams.get('status') ?? 'PENDING';
  const mine = url.searchParams.get('mine') === 'true';
  let list = APPROVALS.filter((a) => visible(p, DATASETS.find((d) => d.id === a.datasetId)));
  if (status !== 'all') list = list.filter((a) => a.status === status);
  if (mine) list = list.filter((a) => canDecideFor(p, a) && a.requestedById !== p.personId);
  else if (!hasRole(p, 'DataOwner', 'DataSteward', 'Admin')) list = list.filter((a) => a.requestedById === p.personId);
  send(res, 200, list.map(approvalView));
});
route('GET', '/api/v1/approvals/:id', (_req, res, { params }) => {
  const a = APPROVALS.find((x) => x.id === params.id);
  if (!a) return problem(res, 404, 'Not found', 'Request not found.');
  send(res, 200, approvalDetail(a));
});
route('POST', '/api/v1/approvals', async (req, res, { p }) => {
  const body = await readBody(req);
  const d = body && findDataset(body.datasetId);
  if (!d || !['ACCESS', 'CERTIFICATION', 'SCHEMA_CHANGE'].includes(body.type)) return problem(res, 400, 'Bad request', 'type and datasetId are required.');
  const risk = body.type === 'CERTIFICATION' ? 'MEDIUM' : body.type === 'ACCESS' ? ({ RESTRICTED: 'HIGH', CONFIDENTIAL: 'MEDIUM' }[d.classification] ?? 'LOW') : (body.detail?.downstreamCount ?? 0) >= 5 ? 'HIGH' : 'MEDIUM';
  const a = {
    id: `AR-${++approvalSeq}`, type: body.type, summary: body.summary ?? '', datasetId: d.id, dataset: d.qualifiedName, requestedById: p.personId,
    requestedAt: iso(now()), risk, status: 'PENDING', detail: { ...(body.detail ?? {}), justification: body.justification ?? '' }, impact: null,
    history: [{ at: iso(now()), actor: PEOPLE[p.personId].name, action: 'SUBMITTED', note: null }],
  };
  APPROVALS.unshift(a);
  addMessage('TEAMS', `${CERT_LABEL[a.type] ?? a.type.toLowerCase()} request ${a.id} for ${d.qualifiedName} waits for ${d.owner}`);
  audit(PEOPLE[p.personId].name, 'APPROVAL_REQUESTED', 'approval_request', a.id, { type: a.type });
  send(res, 201, approvalView(a));
});
route('POST', '/api/v1/approvals/:id/decision', async (req, res, { p, params }) => {
  const a = APPROVALS.find((x) => x.id === params.id);
  if (!a) return problem(res, 404, 'Not found', 'Request not found.');
  if (a.requestedById === p.personId) return problem(res, 403, 'Forbidden', 'The requester cannot approve their own change.');
  if (!canDecideFor(p, a)) return problem(res, 403, 'Forbidden', 'Only the domain owner, a steward or an admin can decide this request.');
  const body = await readBody(req);
  const decision = body?.decision;
  if (!['APPROVE', 'REJECT', 'REQUEST_INFO'].includes(decision)) return problem(res, 400, 'Bad request', 'decision must be APPROVE, REJECT or REQUEST_INFO.');
  if (a.status !== 'PENDING') return problem(res, 409, 'Conflict', `Request is ${a.status.toLowerCase().replace('_', ' ')}.`);
  const d = DATASETS.find((x) => x.id === a.datasetId);
  if (decision === 'APPROVE' && a.type === 'CERTIFICATION') {
    const unmet = certificationChecks(d).filter((c) => !c.ok).map((c) => c.name);
    if (unmet.length) return problem(res, 422, 'Unprocessable', 'Certification rules are not met.', { errors: unmet });
    d.certification = 'CERTIFIED';
    d.certifiedAt = iso(now());
    d.certificationExpiresAt = iso(now() + 365 * DAY);
  }
  a.status = { APPROVE: 'APPROVED', REJECT: 'REJECTED', REQUEST_INFO: 'INFO_REQUESTED' }[decision];
  a.decidedAt = iso(now());
  a.decisionReason = body.reason ?? null;
  const actor = PEOPLE[p.personId].name;
  a.history.push({ at: iso(now()), actor, action: a.status, note: body.reason ?? null });
  audit(actor, `APPROVAL_${a.status}`, 'approval_request', a.id, { reason: body.reason ?? null });
  send(res, 200, approvalDetail(a));
});
route('POST', '/api/v1/approvals/:id/resubmit', (_req, res, { p, params }) => {
  const a = APPROVALS.find((x) => x.id === params.id);
  if (!a) return problem(res, 404, 'Not found', 'Request not found.');
  if (a.requestedById !== p.personId) return problem(res, 403, 'Forbidden', 'Only the requester can resubmit.');
  if (a.status !== 'INFO_REQUESTED') return problem(res, 409, 'Conflict', 'Only requests waiting for details can be resubmitted.');
  a.status = 'PENDING';
  a.history.push({ at: iso(now()), actor: PEOPLE[p.personId].name, action: 'RESUBMITTED', note: null });
  send(res, 200, approvalView(a));
});

// Admin
const adminOnly = (handler, roles = ['Admin', 'DataSteward']) => (req, res, ctx) =>
  hasRole(ctx.p, ...roles) ? handler(req, res, ctx) : problem(res, 403, 'Forbidden', 'Admin or steward role required.');
route('GET', '/api/v1/admin/integration-messages', adminOnly((_req, res, { url }) => {
  const channel = url.searchParams.get('channel');
  send(res, 200, paged(MESSAGES.filter((m) => !channel || m.channel === channel), url));
}));
route('GET', '/api/v1/admin/events', adminOnly((_req, res, { url }) => send(res, 200, paged(EVENTS, url))));
route('GET', '/api/v1/admin/audit', adminOnly((_req, res, { url }) => send(res, 200, paged(AUDIT, url))));
for (const [path, action] of [['/api/v1/admin/certification/expire', 'CERTIFICATION_EXPIRY_RUN'], ['/api/v1/admin/search/reindex', 'SEARCH_REINDEX'], ['/api/v1/admin/catalog/sync', 'CATALOG_SYNC']]) {
  route('POST', path, adminOnly((_req, res, { p }) => {
    audit(PEOPLE[p.personId].name, action, 'job', action.toLowerCase());
    send(res, 202, { status: 'ACCEPTED' });
  }, ['Admin']));
}

// ---------------------------------------------------------------- server
const server = createServer(async (req, res) => {
  const url = new URL(req.url ?? '/', `http://${req.headers.host ?? 'localhost'}`);
  if (url.pathname === '/actuator/health') return send(res, 200, { status: 'UP' });
  const r = routes.find((x) => x.method === req.method && x.re.test(url.pathname));
  if (!r) {
    const other = routes.some((x) => x.re.test(url.pathname));
    return other ? problem(res, 405, 'Method not allowed', `${req.method} is not supported here.`) : problem(res, 404, 'Not found', `No mock for ${url.pathname}.`);
  }
  const m = r.re.exec(url.pathname);
  const params = Object.fromEntries(r.keys.map((k, i) => [k, m[i + 1]]));
  const p = personaFromRequest(req);
  if (!r.public && !p) return problem(res, 401, 'Unauthorized', 'Sign in first (POST /api/v1/auth/dev-token).');
  try {
    await r.handler(req, res, { p, params, url });
  } catch (err) {
    console.error(err);
    problem(res, 500, 'Mock error', String(err?.message ?? err));
  }
});

server.listen(PORT, () => console.log(`DataTrust mock API on http://localhost:${PORT} (synthetic data)`));
