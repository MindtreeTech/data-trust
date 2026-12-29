import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { RouterLink } from '@angular/router';
import { ApprovalDetail, Decision } from '../../core/api/api.models';
import { ApiService, errorMessage } from '../../core/api/api.service';
import { AuthService } from '../../core/auth/auth.service';
import { AppConfigService } from '../../core/config/app-config';
import { humanise, shortDate } from '../../core/format/format';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { Icon } from '../../shared/icon';
import { Pill } from '../../shared/pill';
import { StateView } from '../../shared/state-view';

export const SELF_APPROVAL_MESSAGE = 'The requester cannot approve their own change.';

/** Key/value rows for the details card, by request type (approvals mock-up). */
export function detailRows(a: ApprovalDetail): { label: string; value: string; pill?: boolean }[] {
  const d = a.detail ?? {};
  const imp = a.impact ?? {};
  const str = (v: unknown) => (v == null || v === '' ? '—' : String(v));
  const rows: { label: string; value: string; pill?: boolean }[] = [];
  if (a.type === 'SCHEMA_CHANGE') {
    rows.push({ label: 'Change', value: str(d['change'] ?? a.summary) });
    rows.push({ label: 'Downstream assets', value: str(imp.downstreamAssets ?? d['downstreamCount']) });
    rows.push({ label: 'Owners notified', value: str(imp.ownersNotified) });
    rows.push({ label: 'Tests', value: str(imp.tests), pill: !!imp.tests });
    rows.push({ label: 'Planned release', value: imp.plannedRelease ? shortDate(imp.plannedRelease) : '—' });
    rows.push({ label: 'Rollback', value: str(imp.rollback) });
  } else if (a.type === 'ACCESS') {
    rows.push({ label: 'Role', value: str(d['role'] ?? a.summary) });
    if (d['classification']) rows.push({ label: 'Classification', value: humanise(String(d['classification'])) });
    if (d['expires'] || d['expiresAt']) rows.push({ label: 'Access until', value: shortDate(String(d['expires'] ?? d['expiresAt']), true) });
  }
  rows.push({ label: 'Requested by', value: a.requestedBy });
  rows.push({ label: 'Requested', value: `${a.age} ago` });
  if (d['justification']) rows.push({ label: 'Justification', value: String(d['justification']) });
  return rows;
}

/** Approval detail with Approve / Reject / Ask for details (FR-7). The API enforces who may decide. */
@Component({
  selector: 'dt-approval-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatInputModule, Pill, StateView, Icon, ...FORMAT_PIPES],
  host: { class: 'dt-card', role: 'region', 'aria-labelledby': 'approval-panel-title' },
  template: `
    @if (approval.error()) {
      <dt-state kind="error" [message]="err(approval.error())" (retry)="approval.reload()" />
    } @else if (!a()) {
      <dt-state kind="loading" />
    } @else {
      @let x = a()!;
      <div class="dt-card__header">
        <h2 class="dt-card__title" id="approval-panel-title">{{ typeLabel() }} details</h2>
        <dt-pill [status]="x.status" />
      </div>
      <div class="dt-card__body">
        <p class="dt-muted">{{ x.id }} · <a class="dt-cell-link" [routerLink]="['/datasets', x.datasetId]">{{ x.dataset }}</a></p>
        <dl class="dt-kv">
          @for (r of rows(); track r.label) {
            <dt>{{ r.label }}</dt>
            <dd>
              @if (r.pill) {
                <dt-pill [status]="r.value" [label]="r.value" />
              } @else {
                {{ r.value }}
              }
            </dd>
          }
        </dl>

        @if (x.checks?.length) {
          <h3 class="dt-checks-title" id="checks-title">Certification checklist</h3>
          <ul class="dt-checks" aria-labelledby="checks-title">
            @for (c of x.checks; track c.name) {
              <li [class.dt-check--fail]="!c.ok">
                <dt-icon [name]="c.ok ? 'check' : 'close'" [size]="16" [label]="c.ok ? 'Met' : 'Not met'" />
                <span>{{ c.name }}</span>
              </li>
            }
          </ul>
          @if (unmet().length) {
            <p class="dt-banner dt-banner--warn" role="status">{{ unmet().length }} check(s) not met. Certification cannot be approved until they are.</p>
          }
        }

        @if (auth.canDecide() && x.status === 'PENDING') {
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="dt-reason">
            <mat-label>Reason or question</mat-label>
            <textarea matInput name="reason" rows="2" [ngModel]="reason()" (ngModelChange)="reason.set($event)"></textarea>
            <mat-hint>Needed to reject or to ask for details.</mat-hint>
          </mat-form-field>
          <div class="dt-toolbar dt-decide">
            <button mat-flat-button type="button" (click)="decide('APPROVE')" [disabled]="busy() || isOwnRequest()">Approve</button>
            <button mat-stroked-button type="button" (click)="decide('REJECT')" [disabled]="busy() || isOwnRequest()">Reject</button>
            <button mat-stroked-button type="button" (click)="decide('REQUEST_INFO')" [disabled]="busy() || isOwnRequest()">Ask for details</button>
          </div>
        }
        @if (x.status === 'INFO_REQUESTED' && isOwnRequest()) {
          <div class="dt-toolbar dt-decide">
            <button mat-flat-button type="button" (click)="resubmit()" [disabled]="busy()">Resubmit</button>
          </div>
        }
        <p class="dt-self-note" [class.dt-self-note--active]="isOwnRequest()">{{ selfMessage }}</p>
        @if (error(); as e) {
          <div class="dt-banner dt-banner--bad" role="alert">{{ e }}</div>
        }

        @if (x.history?.length) {
          <h3 class="dt-checks-title">History</h3>
          <ol class="dt-history">
            @for (h of x.history; track $index) {
              <li><span class="dt-muted">{{ h.at | dtDateTime }} · {{ h.actor }}</span> · {{ h.action | dtHumanise }}@if (h.note) {: {{ h.note }}}</li>
            }
          </ol>
        }
      </div>
    }
  `,
  styles: `
    .dt-checks-title { font-size: 14px; margin: 14px 0 6px; }
    .dt-checks { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 4px; font-size: 13px; }
    .dt-checks li { display: flex; gap: 6px; align-items: center; color: var(--dt-good); }
    .dt-checks li span { color: var(--dt-text); }
    .dt-checks li.dt-check--fail { color: var(--dt-bad); }
    .dt-reason { width: 100%; margin-top: 12px; }
    .dt-decide { margin-top: 10px; }
    .dt-self-note { font-size: 12px; color: var(--dt-text-muted); margin: 6px 0 0; }
    .dt-self-note--active { color: var(--dt-bad); font-weight: 600; }
    .dt-history { margin: 0; padding-left: 18px; font-size: 13px; }
    .dt-banner { margin-top: 8px; }
  `,
})
export class ApprovalPanel {
  private readonly cfg = inject(AppConfigService);
  private readonly api = inject(ApiService);
  protected readonly auth = inject(AuthService);

  readonly approvalId = input.required<string>();
  readonly decided = output<ApprovalDetail>();

  protected readonly selfMessage = SELF_APPROVAL_MESSAGE;
  protected readonly approval = httpResource<ApprovalDetail>(() =>
    this.cfg.api(`/approvals/${encodeURIComponent(this.approvalId())}`),
  );
  protected readonly a = computed(() => (this.approval.hasValue() ? this.approval.value() : null));
  protected readonly rows = computed(() => (this.a() ? detailRows(this.a()!) : []));
  protected readonly typeLabel = computed(() => humanise(this.a()?.type));
  protected readonly unmet = computed(() => (this.a()?.checks ?? []).filter((c) => !c.ok));
  protected readonly isOwnRequest = computed(() => {
    const me = this.auth.me();
    return !!me && this.a()?.requestedById === me.id;
  });

  protected readonly reason = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected err(e: unknown): string {
    return errorMessage(e);
  }

  protected async decide(decision: Decision): Promise<void> {
    const x = this.a();
    if (!x) return;
    if (this.isOwnRequest()) {
      this.error.set(SELF_APPROVAL_MESSAGE);
      return;
    }
    const reason = this.reason().trim();
    if (decision !== 'APPROVE' && !reason) {
      this.error.set(decision === 'REJECT' ? 'Give a reason for rejecting.' : 'Say what details you need.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const updated = await this.api.decide(x.id, decision, reason || undefined);
      this.reason.set('');
      this.approval.reload();
      this.decided.emit(updated);
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async resubmit(): Promise<void> {
    const x = this.a();
    if (!x) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      await this.api.resubmit(x.id);
      this.approval.reload();
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
