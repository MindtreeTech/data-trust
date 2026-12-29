import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSnackBar } from '@angular/material/snack-bar';
import { MatTabsModule } from '@angular/material/tabs';
import { AuditEntry, IntegrationMessage, OutboxEvent, Paged } from '../../core/api/api.models';
import { ApiService, errorMessage } from '../../core/api/api.service';
import { AuthService } from '../../core/auth/auth.service';
import { AppConfigService } from '../../core/config/app-config';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { PageTitle } from '../../shared/page-title';
import { Pill } from '../../shared/pill';
import { StateView } from '../../shared/state-view';

const SIZE = 25;

/** Admin (Admin and Steward): ServiceNow/Teams messages, Event Grid events and the audit log (FR-8). */
@Component({
  selector: 'dt-admin-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatTabsModule, MatButtonModule, MatButtonToggleModule, MatPaginatorModule, Pill, StateView, ...FORMAT_PIPES],
  templateUrl: './admin.page.html',
  styles: `
    .dt-admin-actions { margin-bottom: 12px; }
    .dt-tab { padding: 12px 4px; }
    code { font-size: 12px; overflow-wrap: anywhere; }
  `,
})
export class AdminPage {
  private readonly cfg = inject(AppConfigService);
  private readonly api = inject(ApiService);
  private readonly snack = inject(MatSnackBar);
  protected readonly auth = inject(AuthService);

  protected readonly channel = signal<'' | 'SERVICENOW' | 'TEAMS'>('');
  protected readonly msgPage = signal(0);
  protected readonly evtPage = signal(0);
  protected readonly auditPage = signal(0);
  protected readonly busy = signal(false);

  protected readonly messages = httpResource<Paged<IntegrationMessage>>(() => ({
    url: this.cfg.api('/admin/integration-messages'),
    params: { ...(this.channel() ? { channel: this.channel() } : {}), page: this.msgPage(), size: SIZE },
  }));
  protected readonly events = httpResource<Paged<OutboxEvent>>(() => ({
    url: this.cfg.api('/admin/events'),
    params: { page: this.evtPage(), size: SIZE },
  }));
  protected readonly audit = httpResource<Paged<AuditEntry>>(() => ({
    url: this.cfg.api('/admin/audit'),
    params: { page: this.auditPage(), size: SIZE },
  }));

  protected readonly msgs = computed(() => (this.messages.hasValue() ? this.messages.value() : null));
  protected readonly evts = computed(() => (this.events.hasValue() ? this.events.value() : null));
  protected readonly logs = computed(() => (this.audit.hasValue() ? this.audit.value() : null));

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set('Admin'));
  }

  protected setChannel(c: '' | 'SERVICENOW' | 'TEAMS'): void {
    this.channel.set(c);
    this.msgPage.set(0);
  }

  protected page(which: 'msg' | 'evt' | 'audit', e: PageEvent): void {
    ({ msg: this.msgPage, evt: this.evtPage, audit: this.auditPage })[which].set(e.pageIndex);
  }

  protected err(e: unknown): string {
    return errorMessage(e);
  }

  protected async run(path: '/admin/certification/expire' | '/admin/search/reindex' | '/admin/catalog/sync', label: string): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.adminAction(path);
      this.snack.open(`${label}: started.`, 'Close', { duration: 3000 });
      this.audit.reload();
      this.events.reload();
    } catch (e) {
      this.snack.open(`${label} failed: ${errorMessage(e)}`, 'Close', { duration: 6000 });
    } finally {
      this.busy.set(false);
    }
  }
}
