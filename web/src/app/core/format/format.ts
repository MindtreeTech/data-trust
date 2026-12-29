/** Pure formatting helpers (en-AU). Pipes and grid formatters wrap these. */

export type Tone = 'good' | 'warn' | 'bad' | 'neutral' | 'info' | 'teal';

const LOCALE = 'en-AU';
const DASH = '—';

/** Freshness as in the catalogue mock-up: "2 h", "1 day", "3 days"; "< 1 h" for recent loads. */
export function freshnessText(hours: number | null | undefined): string {
  if (hours == null || !Number.isFinite(hours) || hours < 0) return DASH;
  if (hours < 1) return '< 1 h';
  if (hours < 24) return `${Math.floor(hours)} h`;
  const days = Math.floor(hours / 24);
  return days === 1 ? '1 day' : `${days} days`;
}

/** "2 h ago", "3 days ago" from an ISO timestamp. */
export function relativeTime(iso: string | null | undefined, now: Date = new Date()): string {
  if (!iso) return DASH;
  const t = Date.parse(iso);
  if (Number.isNaN(t)) return DASH;
  const minutes = Math.max(0, (now.getTime() - t) / 60_000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${Math.floor(minutes)} min ago`;
  return `${freshnessText(minutes / 60)} ago`;
}

/** Quality score shown as an integer (API sends 1 decimal). */
export function scoreText(score: number | null | undefined): string {
  return score == null || !Number.isFinite(score) ? DASH : String(Math.round(score));
}

/** Score colour: green ≥ 90, amber 80–89, red < 80 (on the integer shown). */
export function scoreTone(score: number | null | undefined): Tone {
  if (score == null || !Number.isFinite(score)) return 'neutral';
  const s = Math.round(score);
  if (s >= 90) return 'good';
  if (s >= 80) return 'warn';
  return 'bad';
}

/** SLA colour: past = red, due within a business day = amber, otherwise neutral. */
export function slaTone(state: string | null | undefined): Tone {
  if (state === 'PAST') return 'bad';
  if (state === 'DUE') return 'warn';
  return 'neutral';
}

const TONES: Record<string, Tone> = {
  // certification
  CERTIFIED: 'good',
  IN_REVIEW: 'warn',
  NOT_CERTIFIED: 'neutral',
  SUSPENDED: 'bad',
  // severity
  CRITICAL: 'bad',
  MEDIUM: 'warn',
  LOW: 'neutral',
  // risk (LOW risk is shown green in the approvals mock-up)
  RISK_LOW: 'good',
  RISK_MEDIUM: 'warn',
  RISK_HIGH: 'bad',
  HIGH: 'bad',
  // issue status
  OPEN: 'info',
  ASSIGNED: 'neutral',
  INVESTIGATING: 'warn',
  FIX_IN_TEST: 'teal',
  WAITING_ON_SOURCE: 'neutral',
  RESOLVED: 'good',
  CLOSED: 'neutral',
  // approvals
  PENDING: 'warn',
  APPROVED: 'good',
  REJECTED: 'bad',
  INFO_REQUESTED: 'info',
  // runs, messages, tests
  PASSED: 'good',
  FAILED: 'bad',
  ERROR: 'bad',
  SENT: 'good',
  DELIVERED: 'good',
  QUEUED: 'warn',
};

export function toneFor(status: string | null | undefined): Tone {
  return (status && TONES[status.toUpperCase().replace(/\s+/g, '_')]) || 'neutral';
}

export function riskTone(risk: string | null | undefined): Tone {
  return risk ? (TONES[`RISK_${risk.toUpperCase()}`] ?? 'neutral') : 'neutral';
}

/** "IN_REVIEW" → "In review", "FIX_IN_TEST" → "Fix in test", "SCHEMA_CHANGE" → "Schema change". */
export function humanise(code: string | null | undefined): string {
  if (!code) return DASH;
  const words = code.replace(/[_-]+/g, ' ').trim().toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** Dataset name without the layer prefix, as in the issue tracker ("gold.dim_vendor" → "dim_vendor"). */
export function shortDatasetName(qualifiedName: string | null | undefined): string {
  if (!qualifiedName) return DASH;
  const i = qualifiedName.indexOf('.');
  return i >= 0 ? qualifiedName.slice(i + 1) : qualifiedName;
}

export function integer(v: number | null | undefined): string {
  return v == null || !Number.isFinite(v) ? DASH : Math.round(v).toLocaleString(LOCALE);
}

export function decimal(v: number | null | undefined, digits = 1): string {
  return v == null || !Number.isFinite(v)
    ? DASH
    : v.toLocaleString(LOCALE, { minimumFractionDigits: digits, maximumFractionDigits: digits });
}

export function percent(v: number | null | undefined, digits = 1): string {
  return v == null || !Number.isFinite(v) ? DASH : `${decimal(v, digits)}%`;
}

/** "18.4M", "412K", "950". */
export function compactNumber(v: number | null | undefined): string {
  if (v == null || !Number.isFinite(v)) return DASH;
  const abs = Math.abs(v);
  if (abs >= 1e9) return `${trim(v / 1e9)}B`;
  if (abs >= 1e6) return `${trim(v / 1e6)}M`;
  if (abs >= 1e3) return `${trim(v / 1e3)}K`;
  return String(Math.round(v));
}

function trim(n: number): string {
  return (Math.round(n * 10) / 10).toString();
}

/** "21 Oct" (or "21 Oct 2026"). */
export function shortDate(iso: string | null | undefined, withYear = false): string {
  if (!iso) return DASH;
  const d = new Date(iso.length === 10 ? `${iso}T00:00:00Z` : iso);
  if (Number.isNaN(d.getTime())) return DASH;
  return d.toLocaleDateString(LOCALE, {
    day: 'numeric',
    month: 'short',
    ...(withYear ? { year: 'numeric' } : {}),
    timeZone: 'UTC',
  });
}

/** "21 Oct 2026, 14:05" in the user's time zone. */
export function dateTime(iso: string | null | undefined): string {
  if (!iso) return DASH;
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return DASH;
  return d.toLocaleString(LOCALE, {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  });
}

/** Month label for chart axes ("May"). */
export function monthLabel(iso: string): string {
  const d = new Date(iso.length === 10 ? `${iso}T00:00:00Z` : iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleDateString(LOCALE, { month: 'short', timeZone: 'UTC' });
}
