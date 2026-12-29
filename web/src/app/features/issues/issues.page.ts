import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, RowClickedEvent } from 'ag-grid-community';
import { firstValueFrom } from 'rxjs';
import { Domain, Issue, IssueSummary, Paged } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AppConfigService } from '../../core/config/app-config';
import { shortDatasetName, slaTone } from '../../core/format/format';
import { NewIssueDialog, NewIssueDialogData } from '../../shared/dialogs/new-issue-dialog';
import { BASE_GRID_OPTIONS, DEFAULT_COL_DEF, DT_GRID_THEME, PillCellRenderer } from '../../shared/grid/grid';
import { PageTitle } from '../../shared/page-title';
import { StateView } from '../../shared/state-view';
import { IssuePanel } from './issue-panel';

export type IssueView = 'open' | 'mine' | 'pastSla' | 'all';
export const ISSUE_PAGE_SIZE = 25;

/** Query parameters for GET /issues for a toolbar view. */
export function issueQuery(view: IssueView, domain: string | null, page: number): Record<string, string | number> {
  const q: Record<string, string | number> = { status: view === 'all' ? 'all' : 'open', page, size: ISSUE_PAGE_SIZE };
  if (view === 'mine') q['mine'] = 'true';
  if (view === 'pastSla') q['pastSla'] = 'true';
  if (domain) q['domain'] = domain;
  return q;
}

/** Screen 4: Issue tracker. Prioritises data issues by severity and SLA (FR-6). */
@Component({
  selector: 'dt-issues-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatMenuModule, MatPaginatorModule, AgGridAngular, StateView, IssuePanel],
  templateUrl: './issues.page.html',
  styles: `
    .dt-issues-toolbar { margin-bottom: 12px; }
    .dt-view--on { background: var(--dt-brand-soft) !important; font-weight: 700; }
  `,
})
export class IssuesPage {
  private readonly cfg = inject(AppConfigService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly view = input<string | undefined>();
  readonly domain = input<string | undefined>();
  readonly page = input<string | undefined>();
  /** Selected issue (side panel). */
  readonly id = input<string | undefined>();

  protected readonly currentView = computed<IssueView>(() => {
    const v = this.view();
    return v === 'mine' || v === 'pastSla' || v === 'all' ? v : 'open';
  });
  protected readonly pageIndex = computed(() => Math.max(0, Number(this.page() ?? 0) || 0));

  protected readonly summary = httpResource<IssueSummary>(() => this.cfg.api('/issues/summary'));
  protected readonly domains = httpResource<Domain[]>(() => this.cfg.api('/domains'), { defaultValue: [] });
  protected readonly issues = httpResource<Paged<Issue>>(() => ({
    url: this.cfg.api('/issues'),
    params: issueQuery(this.currentView(), this.domain() ?? null, this.pageIndex()),
  }));

  protected readonly rows = computed(() => (this.issues.hasValue() ? this.issues.value().items : []));
  protected readonly total = computed(() => (this.issues.hasValue() ? this.issues.value().total : 0));
  protected readonly counts = computed(() => (this.summary.hasValue() ? this.summary.value() : null));
  protected readonly domainLabel = computed(() => {
    const code = this.domain();
    if (!code) return 'All';
    return this.domains.value().find((d) => d.code === code)?.name ?? code;
  });

  protected readonly theme = DT_GRID_THEME;
  protected readonly defaultColDef = DEFAULT_COL_DEF;
  protected readonly gridOptions = { ...BASE_GRID_OPTIONS, rowSelection: { mode: 'singleRow' as const, checkboxes: false, enableClickSelection: true } };
  protected readonly rowId = (p: { data: Issue }) => p.data.id;
  protected readonly columns: ColDef<Issue>[] = [
    { field: 'id', headerName: 'ID', width: 100 },
    { field: 'title', headerName: 'Issue', minWidth: 200, flex: 2, tooltipField: 'title' },
    { field: 'dataset', headerName: 'Dataset', minWidth: 150, flex: 1.3, valueFormatter: (p) => shortDatasetName(p.value as string), tooltipField: 'dataset' },
    { field: 'severity', headerName: 'Severity', width: 110, cellRenderer: PillCellRenderer },
    { field: 'owner', headerName: 'Owner', minWidth: 130, flex: 1.1 },
    {
      field: 'slaText',
      headerName: 'SLA',
      minWidth: 110,
      flex: 0.9,
      cellClassRules: { 'dt-bad-text': (p) => slaTone(p.data?.slaState) === 'bad' },
      comparator: (_a, _b, na, nb) => Date.parse(na.data?.slaDueAt ?? '') - Date.parse(nb.data?.slaDueAt ?? ''),
    },
    { field: 'status', headerName: 'Status', minWidth: 150, flex: 1.1, cellRenderer: PillCellRenderer },
  ];

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set('Data issues'));
  }

  protected setView(view: IssueView): void {
    this.navigate({ view: view === 'open' ? null : view, page: null });
  }

  protected setDomain(code: string | null): void {
    this.navigate({ domain: code, page: null });
  }

  protected onPage(e: PageEvent): void {
    this.navigate({ page: e.pageIndex || null });
  }

  protected select(e: RowClickedEvent<Issue>): void {
    if (e.data) this.navigate({ id: e.data.id });
  }

  protected keySelect(e: { event?: Event | null; data?: Issue }): void {
    if ((e.event as KeyboardEvent | null)?.key === 'Enter' && e.data) this.navigate({ id: e.data.id });
  }

  protected closePanel(): void {
    this.navigate({ id: null });
  }

  protected refresh(): void {
    this.issues.reload();
    this.summary.reload();
  }

  protected async newIssue(): Promise<void> {
    const ref = this.dialog.open<NewIssueDialog, NewIssueDialogData, Issue>(NewIssueDialog, { data: {}, width: '520px', maxWidth: '95vw' });
    const issue = await firstValueFrom(ref.afterClosed());
    if (!issue) return;
    this.snack.open(`Issue ${issue.id} created.`, 'Close', { duration: 4000 });
    this.refresh();
    this.navigate({ id: issue.id });
  }

  protected errorText(): string {
    return errorMessage(this.issues.error());
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}
