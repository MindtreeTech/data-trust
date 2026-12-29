import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { Router } from '@angular/router';
import { Approval } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AuthService } from '../../core/auth/auth.service';
import { AppConfigService } from '../../core/config/app-config';
import { humanise, riskTone } from '../../core/format/format';
import { PageTitle } from '../../shared/page-title';
import { Pill } from '../../shared/pill';
import { StateView } from '../../shared/state-view';
import { ApprovalPanel } from './approval-panel';

/** Screen 5: Owner approvals: access, certification and schema changes, with impact details (FR-7). */
@Component({
  selector: 'dt-approvals-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonToggleModule, Pill, StateView, ApprovalPanel],
  templateUrl: './approvals.page.html',
  styles: `
    .dt-req-button { background: none; border: none; padding: 2px 0; font: inherit; text-align: left; cursor: pointer; color: var(--dt-text); min-height: 24px; }
    .dt-req-button:hover { text-decoration: underline; }
    .dt-approvals tbody tr { cursor: pointer; }
    .dt-approvals tbody tr:hover td { background: #f6f7fa; }
  `,
})
export class ApprovalsPage {
  private readonly cfg = inject(AppConfigService);
  private readonly router = inject(Router);
  protected readonly auth = inject(AuthService);

  readonly show = input<string | undefined>();
  readonly id = input<string | undefined>();

  /** Deciders default to their queue; other users see the requests visible to them. */
  protected readonly mode = computed<'mine' | 'all'>(() =>
    this.show() === 'all' || !this.auth.canDecide() ? 'all' : 'mine',
  );

  protected readonly approvals = httpResource<Approval[]>(() => ({
    url: this.cfg.api('/approvals'),
    params: (this.mode() === 'mine' ? { status: 'PENDING', mine: 'true' } : { status: 'all' }) as Record<string, string>,
  }));
  protected readonly rows = computed(() => (this.approvals.hasValue() ? this.approvals.value() : []));
  protected readonly selectedId = computed(() => this.id() ?? this.rows()[0]?.id ?? null);
  protected readonly heading = computed(() => (this.mode() === 'mine' ? 'Waiting for your decision' : 'All requests'));

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set(this.auth.canDecide() ? 'Owner approvals' : 'Requests'));
  }

  protected typeLabel(a: Approval): string {
    return humanise(a.type);
  }

  protected riskTone = riskTone;

  protected select(a: Approval): void {
    void this.router.navigate([], { queryParams: { id: a.id }, queryParamsHandling: 'merge' });
  }

  protected setMode(mode: 'mine' | 'all'): void {
    void this.router.navigate([], { queryParams: { show: mode === 'mine' ? null : 'all', id: null }, queryParamsHandling: 'merge' });
  }

  protected errorText(): string {
    return errorMessage(this.approvals.error());
  }
}
