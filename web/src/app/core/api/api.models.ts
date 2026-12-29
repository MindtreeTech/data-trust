/** API shapes from docs/CONTRACT.md section 6. */

export type Role =
  | 'DataConsumer'
  | 'DataOwner'
  | 'DataSteward'
  | 'DataEngineer'
  | 'DataOfficeLead'
  | 'Admin'
  | 'Pipeline';

export type Certification = 'CERTIFIED' | 'IN_REVIEW' | 'NOT_CERTIFIED' | 'SUSPENDED';
export type Severity = 'CRITICAL' | 'MEDIUM' | 'LOW';
export type Dimension = 'COMPLETENESS' | 'ACCURACY' | 'TIMELINESS' | 'UNIQUENESS' | 'VALIDITY';
export type IssueStatus =
  | 'OPEN'
  | 'ASSIGNED'
  | 'INVESTIGATING'
  | 'FIX_IN_TEST'
  | 'WAITING_ON_SOURCE'
  | 'RESOLVED'
  | 'CLOSED';
export type SlaState = 'PAST' | 'DUE' | 'OK';
export type ApprovalType = 'ACCESS' | 'CERTIFICATION' | 'SCHEMA_CHANGE';
export type ApprovalStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'INFO_REQUESTED';
export type Risk = 'LOW' | 'MEDIUM' | 'HIGH';
export type Decision = 'APPROVE' | 'REJECT' | 'REQUEST_INFO';

export interface Paged<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

/** RFC 9457 problem details. */
export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  /** Extension used for unmet certification checks (422). */
  errors?: string[];
}

// ---------------------------------------------------------------- identity
export interface Me {
  id: string;
  name: string;
  roles: Role[];
  domains: string[];
}

export interface DevPersona {
  persona: string;
  name: string;
  roles: Role[];
  domains: string[];
}

export interface DevToken {
  token: string;
  expiresAt: string;
}

// ---------------------------------------------------------------- catalogue
export interface GlossaryTermRef {
  id: string;
  term: string;
  definition: string;
}

export interface OwnerRef {
  id: string;
  name: string;
  team: string;
}

export interface DatasetSummary {
  id: string;
  qualifiedName: string;
  name: string;
  description: string;
  domain: string;
  domainName: string;
  owner: string;
  source: string;
  layer: string;
  qualityScore: number | null;
  certification: Certification;
  freshnessHours: number | null;
  lastLoadAt: string | null;
}

export interface FacetValue {
  value: string;
  label?: string;
  count: number;
}

export interface SearchResult {
  total: number;
  items: DatasetSummary[];
  facets: { domain: FacetValue[]; certification: FacetValue[]; source: FacetValue[] };
  terms?: GlossaryTermRef[];
  owners?: OwnerRef[];
  page?: number;
  size?: number;
}

export interface DatasetColumn {
  name: string;
  dataType: string;
  description: string;
  classification: string;
  personal: boolean;
}

export interface DatasetDetail extends DatasetSummary {
  steward: string;
  classification: string;
  rowCount: number | null;
  sensitiveFields: string[];
  certifiedAt: string | null;
  certificationExpiresAt: string | null;
  freshnessSlaHours: number | null;
  columns: DatasetColumn[];
  terms: GlossaryTermRef[];
  activeRules: number;
}

export interface Domain {
  code: string;
  name: string;
  datasetCount: number;
  score: number | null;
  target: number;
}

// ---------------------------------------------------------------- quality
export interface TrendPoint {
  date: string;
  score: number | null;
  target: number;
}

export interface DimensionScore {
  dimension: Dimension;
  score: number | null;
  weight: number;
}

export interface FailingCheck {
  checkRunId: number;
  datasetId: string;
  dataset: string;
  ruleKey: string;
  check: string;
  result: string;
  severity: Severity;
  owner: string;
  finishedAt: string;
}

export interface Scorecard {
  domain: string;
  domainName: string;
  overallScore: number | null;
  target: number;
  checksToday: number;
  passRateToday: number | null;
  criticalFailures: number;
  criticalPastSla: number;
  certifiedPct: number | null;
  certifiedChange90d: number | null;
  trend: TrendPoint[];
  dimensions: DimensionScore[];
  failingChecks: FailingCheck[];
}

export interface Rule {
  id: number;
  ruleKey: string;
  version: number;
  dataset: string;
  name: string;
  dimension: Dimension;
  severity: Severity;
  expectationType: string;
  gitPath: string;
  gitCommit: string;
  active: boolean;
  blocksPublication: boolean;
  lastStatus: 'PASSED' | 'FAILED' | 'ERROR' | null;
  lastRunAt: string | null;
}

export interface DatasetQuality {
  score: number | null;
  score30d: number | null;
  trend: TrendPoint[];
  dimensions: DimensionScore[];
  failingChecks: FailingCheck[];
  rules: Rule[];
}

// ---------------------------------------------------------------- lineage
export type LineageNodeType = 'source' | 'job' | 'dataset' | 'report';

export interface LineageNode {
  id: string;
  name: string;
  type: LineageNodeType;
  subtitle: string;
  datasetId: string | null;
  certification?: Certification | null;
  qualityScore?: number | null;
}

export interface LineageEdge {
  from: string;
  to: string;
}

export interface Lineage {
  focus: string;
  nodes: LineageNode[];
  edges: LineageEdge[];
}

export interface ImpactRow {
  asset: string;
  type: string;
  owner: string;
  users30d: number;
}

export interface ChangeRow {
  at: string;
  summary: string;
}

// ---------------------------------------------------------------- issues
export interface Issue {
  id: string;
  title: string;
  dataset: string;
  datasetId: string;
  severity: Severity;
  owner: string;
  assignee: string | null;
  slaDueAt: string | null;
  slaState: SlaState;
  slaText: string;
  status: IssueStatus;
  origin: 'CHECK' | 'MANUAL';
  createdAt: string;
  servicenowRef: string | null;
}

export interface IssueHistory {
  at: string;
  actor: string;
  fromStatus: IssueStatus | null;
  toStatus: IssueStatus | null;
  note: string | null;
}

export interface IssueDetail extends Issue {
  description: string;
  rootCause: string | null;
  history: IssueHistory[];
}

export interface IssueSummary {
  open: number;
  mine: number;
  pastSla: number;
}

export interface NewIssue {
  title: string;
  description: string;
  datasetId: string;
  severity: Severity;
}

export interface IssuePatch {
  status?: IssueStatus;
  assigneeId?: string;
  rootCause?: string;
  note?: string;
}

// ---------------------------------------------------------------- workflow
export interface Approval {
  id: string;
  type: ApprovalType;
  summary: string;
  dataset: string;
  datasetId: string;
  requestedBy: string;
  requestedById: string;
  requestedAt: string;
  age: string;
  risk: Risk;
  status: ApprovalStatus;
}

export interface ApprovalImpact {
  downstreamAssets?: number;
  ownersNotified?: string;
  tests?: string;
  plannedRelease?: string;
  rollback?: string;
}

export interface ApprovalCheck {
  name: string;
  ok: boolean;
}

export interface ApprovalHistory {
  at: string;
  actor: string;
  action: string;
  note?: string | null;
}

export interface ApprovalDetail extends Approval {
  detail: Record<string, unknown>;
  impact?: ApprovalImpact | null;
  checks?: ApprovalCheck[];
  history?: ApprovalHistory[];
}

export interface NewApproval {
  type: ApprovalType;
  datasetId: string;
  summary: string;
  detail: Record<string, unknown>;
  justification: string;
}

// ---------------------------------------------------------------- admin
export interface IntegrationMessage {
  id: string | number;
  channel: 'SERVICENOW' | 'TEAMS';
  subject: string;
  payloadJson?: string;
  status: string;
  externalRef: string | null;
  createdAt: string;
}

export interface OutboxEvent {
  id: string;
  type: string;
  subject: string;
  dataJson?: string;
  createdAt: string;
  status: string;
}

export interface AuditEntry {
  at: string;
  actor: string;
  action: string;
  entity: string;
  entityId: string;
  detailJson?: string;
}
