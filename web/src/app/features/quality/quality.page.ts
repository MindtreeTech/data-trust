import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { Router } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, RowClickedEvent } from 'ag-grid-community';
import { Domain, FailingCheck, Scorecard } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AppConfigService } from '../../core/config/app-config';
import { integer, percent, scoreText } from '../../core/format/format';
import { DimensionBars, ScoreTrend } from '../../shared/chart/quality-charts';
import { BASE_GRID_OPTIONS, DEFAULT_COL_DEF, DT_GRID_THEME, PillCellRenderer } from '../../shared/grid/grid';
import { KpiTile } from '../../shared/kpi-tile';
import { PageTitle } from '../../shared/page-title';
import { StateView } from '../../shared/state-view';

export const DEFAULT_DOMAIN = 'FIN';

/** Screen 2: Quality scorecard per domain, for owners and data office leads (FR-3, FR-4). */
@Component({
  selector: 'dt-quality-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatFormFieldModule, MatSelectModule, AgGridAngular, KpiTile, StateView, ScoreTrend, DimensionBars],
  templateUrl: './quality.page.html',
  styles: `
    .dt-domain-select { width: 220px; }
    .dt-q-toolbar { margin-bottom: 12px; }
  `,
})
export class QualityPage {
  private readonly cfg = inject(AppConfigService);
  private readonly router = inject(Router);

  readonly domain = input<string | undefined>();
  protected readonly code = computed(() => (this.domain() || DEFAULT_DOMAIN).toUpperCase());

  protected readonly domains = httpResource<Domain[]>(() => this.cfg.api('/domains'), { defaultValue: [] });
  protected readonly scorecard = httpResource<Scorecard>(() => ({
    url: this.cfg.api(`/domains/${encodeURIComponent(this.code())}/scorecard`),
    params: { days: 180 },
  }));

  protected readonly s = computed(() => (this.scorecard.hasValue() ? this.scorecard.value() : null));
  protected readonly domainName = computed(
    () => this.s()?.domainName ?? this.domains.value().find((d) => d.code === this.code())?.name ?? this.code(),
  );

  protected readonly tiles = computed(() => {
    const s = this.s();
    const change = s?.certifiedChange90d;
    return [
      { label: 'Overall score', value: scoreText(s?.overallScore), sub: s ? `Target ${scoreText(s.target)}` : '', tone: null },
      { label: 'Checks run today', value: integer(s?.checksToday), sub: s ? `${percent(s.passRateToday)} passed` : '', tone: null },
      {
        label: 'Critical failures',
        value: integer(s?.criticalFailures),
        sub: s ? `${integer(s.criticalPastSla)} past SLA` : '',
        tone: s && s.criticalPastSla > 0 ? ('bad' as const) : null,
      },
      {
        label: 'Certified datasets',
        value: s?.certifiedPct != null ? `${Math.round(s.certifiedPct)}%` : '—',
        sub:
          change == null
            ? ''
            : change === 0
              ? 'No change in 90 days'
              : `${change > 0 ? 'Up' : 'Down'} ${Math.abs(Math.round(change))} points in 90 days`,
        tone: null,
      },
    ];
  });

  protected readonly theme = DT_GRID_THEME;
  protected readonly defaultColDef = DEFAULT_COL_DEF;
  protected readonly gridOptions = { ...BASE_GRID_OPTIONS, overlayNoRowsTemplate: '<span>No failing checks.</span>' };
  protected readonly rowId = (p: { data: FailingCheck }) => String(p.data.checkRunId);
  protected readonly columns: ColDef<FailingCheck>[] = [
    { field: 'dataset', headerName: 'Dataset', minWidth: 180, flex: 1.5 },
    { field: 'check', headerName: 'Check', minWidth: 180, flex: 1.5, tooltipField: 'ruleKey' },
    { field: 'result', headerName: 'Result', minWidth: 130, flex: 1 },
    { field: 'severity', headerName: 'Severity', width: 120, cellRenderer: PillCellRenderer },
    { field: 'owner', headerName: 'Owner', minWidth: 140, flex: 1 },
  ];

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set(`Quality scorecard: ${this.domainName()} domain`));
  }

  protected selectDomain(code: string): void {
    void this.router.navigate([], { queryParams: { domain: code === DEFAULT_DOMAIN ? null : code }, queryParamsHandling: 'merge' });
  }

  protected openCheck(e: RowClickedEvent<FailingCheck>): void {
    if (e.data) void this.router.navigate(['/datasets', e.data.datasetId]);
  }

  protected keyOpen(e: { event?: Event | null; data?: FailingCheck }): void {
    if ((e.event as KeyboardEvent | null)?.key === 'Enter' && e.data) void this.router.navigate(['/datasets', e.data.datasetId]);
  }

  protected errorText(): string {
    return errorMessage(this.scorecard.error());
  }
}
