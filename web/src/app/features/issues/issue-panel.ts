import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, input, linkedSignal, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { IssueDetail, IssuePatch, IssueStatus } from '../../core/api/api.models';
import { ApiService, errorMessage } from '../../core/api/api.service';
import { AuthService } from '../../core/auth/auth.service';
import { AppConfigService } from '../../core/config/app-config';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { Icon } from '../../shared/icon';
import { Pill } from '../../shared/pill';
import { StateView } from '../../shared/state-view';

export const ISSUE_STATUSES: IssueStatus[] = [
  'OPEN',
  'ASSIGNED',
  'INVESTIGATING',
  'FIX_IN_TEST',
  'WAITING_ON_SOURCE',
  'RESOLVED',
  'CLOSED',
];

/** True when the change needs a root cause first (resolving a critical issue, FR-6). */
export function needsRootCause(severity: string, status: IssueStatus, rootCause: string): boolean {
  return severity === 'CRITICAL' && (status === 'RESOLVED' || status === 'CLOSED') && !rootCause.trim();
}

/** Issue detail side panel: status change, assignment, root cause and history. */
@Component({
  selector: 'dt-issue-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, Pill, StateView, Icon, ...FORMAT_PIPES],
  template: `
    <div class="dt-card__header">
      <h2 class="dt-card__title" id="issue-panel-title">{{ issueId() }}</h2>
      <button mat-icon-button type="button" (click)="closed.emit()" aria-label="Close issue details"><dt-icon name="close" /></button>
    </div>
    <div class="dt-card__body">
      @if (issue.error()) {
        <dt-state kind="error" [message]="err(issue.error())" (retry)="issue.reload()" />
      } @else if (!i()) {
        <dt-state kind="loading" />
      } @else {
        @let x = i()!;
        <p class="dt-issue-title"><strong>{{ x.title }}</strong></p>
        <dl class="dt-kv">
          <dt>Dataset</dt><dd><a class="dt-cell-link" [routerLink]="['/datasets', x.datasetId]">{{ x.dataset }}</a></dd>
          <dt>Severity</dt><dd><dt-pill [status]="x.severity" /></dd>
          <dt>Status</dt><dd><dt-pill [status]="x.status" /></dd>
          <dt>SLA</dt><dd [class.dt-bad-text]="x.slaState === 'PAST'">{{ x.slaText }}</dd>
          <dt>Owner</dt><dd>{{ x.owner }}</dd>
          <dt>Assignee</dt><dd>{{ x.assignee ?? 'Unassigned' }}</dd>
          <dt>Origin</dt><dd>{{ x.origin === 'CHECK' ? 'Failed check' : 'Reported by a user' }}</dd>
          <dt>Created</dt><dd>{{ x.createdAt | dtDateTime }}</dd>
          @if (x.servicenowRef) {
            <dt>ServiceNow</dt><dd>{{ x.servicenowRef }}</dd>
          }
        </dl>
        @if (x.description) {
          <p class="dt-issue-desc">{{ x.description }}</p>
        }

        @if (auth.canWorkIssues()) {
          <form class="dt-issue-form" (submit)="$event.preventDefault(); save()">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Status</mat-label>
              <mat-select name="status" [ngModel]="status()" (ngModelChange)="status.set($event)">
                @for (s of statuses; track s) {
                  <mat-option [value]="s">{{ s | dtHumanise }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Root cause</mat-label>
              <textarea matInput name="rootCause" rows="2" [ngModel]="rootCause()" (ngModelChange)="rootCause.set($event)"></textarea>
              @if (x.severity === 'CRITICAL') {
                <mat-hint>Required to resolve a critical issue.</mat-hint>
              }
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Note</mat-label>
              <input matInput name="note" [ngModel]="note()" (ngModelChange)="note.set($event)" />
            </mat-form-field>
            @if (rootCauseMissing()) {
              <div class="dt-banner dt-banner--warn" role="status">Add a root cause before resolving a critical issue.</div>
            }
            @if (error(); as e) {
              <div class="dt-banner dt-banner--bad" role="alert">{{ e }}</div>
            }
            <div class="dt-toolbar">
              <button mat-flat-button type="submit" [disabled]="busy() || rootCauseMissing() || !dirty()">Save</button>
              @if (auth.me(); as me) {
                <button mat-stroked-button type="button" (click)="assignToMe(me.id)" [disabled]="busy()">Assign to me</button>
              }
            </div>
          </form>
        }

        <h3 class="dt-history-title">History</h3>
        <ol class="dt-history">
          @for (h of x.history; track $index) {
            <li>
              <span class="dt-muted">{{ h.at | dtDateTime }} · {{ h.actor }}</span><br />
              @if (h.toStatus) {
                {{ h.fromStatus ? (h.fromStatus | dtHumanise) + ' → ' : '' }}{{ h.toStatus | dtHumanise }}
              }
              @if (h.note) {
                <span>{{ h.toStatus ? ': ' : '' }}{{ h.note }}</span>
              }
            </li>
          } @empty {
            <li class="dt-muted">No history yet.</li>
          }
        </ol>
      }
    </div>
  `,
  styles: `
    .dt-issue-title { margin: 0 0 10px; }
    .dt-issue-desc { font-size: 13px; margin: 12px 0; }
    .dt-issue-form { display: flex; flex-direction: column; gap: 10px; margin: 14px 0; }
    .dt-history-title { font-size: 14px; margin: 14px 0 6px; }
    .dt-history { margin: 0; padding-left: 18px; font-size: 13px; display: flex; flex-direction: column; gap: 6px; }
  `,
  host: { class: 'dt-card', role: 'region', 'aria-labelledby': 'issue-panel-title' },
})
export class IssuePanel {
  private readonly cfg = inject(AppConfigService);
  private readonly api = inject(ApiService);
  protected readonly auth = inject(AuthService);

  readonly issueId = input.required<string>();
  readonly closed = output<void>();
  readonly changed = output<IssueDetail>();

  protected readonly statuses = ISSUE_STATUSES;
  protected readonly issue = httpResource<IssueDetail>(() => this.cfg.api(`/issues/${encodeURIComponent(this.issueId())}`));
  protected readonly i = computed(() => (this.issue.hasValue() ? this.issue.value() : null));

  protected readonly status = linkedSignal<IssueStatus>(() => this.i()?.status ?? 'OPEN');
  protected readonly rootCause = linkedSignal(() => this.i()?.rootCause ?? '');
  protected readonly note = linkedSignal({ source: this.i, computation: () => '' });
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly rootCauseMissing = computed(() => {
    const x = this.i();
    return !!x && needsRootCause(x.severity, this.status(), this.rootCause());
  });
  protected readonly dirty = computed(() => {
    const x = this.i();
    if (!x) return false;
    return this.status() !== x.status || this.rootCause() !== (x.rootCause ?? '') || this.note().trim() !== '';
  });

  protected err(e: unknown): string {
    return errorMessage(e);
  }

  protected async save(): Promise<void> {
    const x = this.i();
    if (!x) return;
    const patch: IssuePatch = {};
    if (this.status() !== x.status) patch.status = this.status();
    if (this.rootCause() !== (x.rootCause ?? '')) patch.rootCause = this.rootCause().trim();
    if (this.note().trim()) patch.note = this.note().trim();
    await this.patch(patch);
  }

  protected async assignToMe(personId: string): Promise<void> {
    await this.patch({ assigneeId: personId });
  }

  private async patch(patch: IssuePatch): Promise<void> {
    const x = this.i();
    if (!x) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      const updated = await this.api.updateIssue(x.id, patch);
      this.issue.set(updated);
      this.changed.emit(updated);
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
